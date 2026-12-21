package com.koushik.krikbuzz;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private static final Pattern EMAIL_RE = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    public record SignupRequest(String email, String password, String name) {
    }

    public record LoginRequest(String email, String password) {
    }

    private final UserRepository users;
    private final JwtService jwt;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public AuthController(UserRepository users, JwtService jwt) {
        this.users = users;
        this.jwt = jwt;
    }

    @PostMapping("/signup")
    public ResponseEntity<?> signup(@RequestBody(required = false) SignupRequest req) {
        if (req == null || isBlank(req.name()) || isBlank(req.email()) || isBlank(req.password())) {
            return badRequest("email, password, and name are required");
        }
        String name = req.name().trim();
        String email = UserRepository.normalizeEmail(req.email());
        if (name.length() > 64) {
            return badRequest("name must be at most 64 characters");
        }
        if (!EMAIL_RE.matcher(email).matches()) {
            return badRequest("enter a valid email address");
        }
        if (req.password().length() < 6 || req.password().getBytes(StandardCharsets.UTF_8).length > 72) {
            return badRequest("password must be 6-72 bytes");
        }
        if (users.existsByEmail(email)) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "Email is already registered"));
        }

        try {
            String hash = encoder.encode(req.password());
            UserRepository.PublicUser user = users.create(name, email, hash, "fan").toPublic();
            String token = jwt.sign(user);
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("token", token, "user", user));
        } catch (DataIntegrityViolationException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("error", "Email is already registered"));
        }
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody(required = false) LoginRequest req) {
        if (req == null || isBlank(req.email()) || isBlank(req.password())) {
            return badRequest("email and password are required");
        }
        UserRepository.UserRow row = users.findByEmail(req.email()).orElse(null);
        if (row == null || !encoder.matches(req.password(), row.passwordHash())) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "Invalid email or password"));
        }
        UserRepository.PublicUser user = row.toPublic();
        String token = jwt.sign(user);
        return ResponseEntity.ok(Map.of("token", token, "user", user));
    }

    @GetMapping("/me")
    public ResponseEntity<?> me(HttpServletRequest request) {
        UserRepository.PublicUser user = AuthFilter.requireUser(request);
        return ResponseEntity.ok(Map.of("user", user));
    }

    private static ResponseEntity<Map<String, String>> badRequest(String message) {
        return ResponseEntity.badRequest().body(Map.of("error", message));
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
