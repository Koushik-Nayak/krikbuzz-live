package com.koushik.krikbuzz;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

@Service
public class JwtService {

    private static final String HMAC_ALG = "HmacSHA256";
    private static final String HEADER_B64 = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));

    public record Header(String alg, String typ) {
    }

    public record Claims(long sub, String username, String email, String role, long iat, long exp) {
    }

    private final byte[] secretBytes;
    private final long ttlSeconds;
    private final ObjectMapper mapper;

    public JwtService(
            @Value("${app.jwt.secret}") String secret,
            @Value("${app.jwt.ttl-hours:72}") long ttlHours,
            ObjectMapper mapper) {
        if (secret == null || secret.isBlank() || secret.length() < 32) {
            throw new IllegalStateException("JWT_SECRET must be set and at least 32 characters long");
        }
        this.secretBytes = secret.getBytes(StandardCharsets.UTF_8);
        this.ttlSeconds = ttlHours * 3600L;
        this.mapper = mapper;
    }

    public String sign(UserRepository.PublicUser user) {
        long now = Instant.now().getEpochSecond();
        Claims claims = new Claims(user.id(), user.username(), user.email(), user.role(), now, now + ttlSeconds);
        String payloadB64 = encodeUrl(mapper.writeValueAsString(claims).getBytes(StandardCharsets.UTF_8));
        String content = HEADER_B64 + "." + payloadB64;
        String sigB64 = encodeUrl(hmac(content));
        return content + "." + sigB64;
    }

    public Optional<UserRepository.PublicUser> verify(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            return Optional.empty();
        }
        try {
            byte[] headerBytes = decodeUrl(parts[0]);
            Header header = mapper.readValue(new String(headerBytes, StandardCharsets.UTF_8), Header.class);
            if (!"HS256".equals(header.alg())) {
                return Optional.empty();
            }
            String content = parts[0] + "." + parts[1];
            byte[] expectedSig = hmac(content);
            byte[] actualSig = decodeUrl(parts[2]);
            if (!MessageDigest.isEqual(expectedSig, actualSig)) {
                return Optional.empty();
            }
            byte[] payloadBytes = decodeUrl(parts[1]);
            Claims claims = mapper.readValue(new String(payloadBytes, StandardCharsets.UTF_8), Claims.class);
            if (claims.exp() <= Instant.now().getEpochSecond()) {
                return Optional.empty();
            }
            return Optional.of(new UserRepository.PublicUser(
                    claims.sub(), claims.username(), claims.email(), claims.role()));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    private byte[] hmac(String content) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALG);
            mac.init(new SecretKeySpec(secretBytes, HMAC_ALG));
            return mac.doFinal(content.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Unable to compute HMAC-SHA256 signature", e);
        }
    }

    private static String encodeUrl(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static byte[] decodeUrl(String text) {
        return Base64.getUrlDecoder().decode(text);
    }
}
