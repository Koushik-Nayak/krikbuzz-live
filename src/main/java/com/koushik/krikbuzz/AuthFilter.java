package com.koushik.krikbuzz;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class AuthFilter extends OncePerRequestFilter {

    public static final String AUTH_USER_ATTR = "krikbuzz.authUser";

    private final JwtService jwtService;

    public AuthFilter(JwtService jwtService) {
        this.jwtService = jwtService;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            String token = header.substring(7).trim();
            jwtService.verify(token).ifPresent(user -> request.setAttribute(AUTH_USER_ATTR, user));
        }
        filterChain.doFilter(request, response);
    }

    public static Optional<UserRepository.PublicUser> currentUser(HttpServletRequest request) {
        Object attr = request.getAttribute(AUTH_USER_ATTR);
        if (attr instanceof UserRepository.PublicUser user) {
            return Optional.of(user);
        }
        return Optional.empty();
    }

    public static UserRepository.PublicUser requireUser(HttpServletRequest request) {
        return currentUser(request).orElseThrow(() -> new ApiException(401, "Sign in required"));
    }

    public static UserRepository.PublicUser requireAdmin(HttpServletRequest request) {
        UserRepository.PublicUser user = requireUser(request);
        if (!"admin".equals(user.role())) {
            throw new ApiException(403, "Admin role required");
        }
        return user;
    }

    public static class ApiException extends RuntimeException {
        private final int status;

        public ApiException(int status, String message) {
            super(message);
            this.status = status;
        }

        public int status() {
            return status;
        }
    }
}
