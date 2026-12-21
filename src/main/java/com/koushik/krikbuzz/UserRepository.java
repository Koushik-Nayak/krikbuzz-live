package com.koushik.krikbuzz;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class UserRepository {

    public record UserRow(long id, String username, String email, String passwordHash, String role) {
        public PublicUser toPublic() {
            return new PublicUser(id, username, email, role);
        }
    }

    public record PublicUser(long id, @com.fasterxml.jackson.annotation.JsonProperty("name") String username, String email, String role) {
    }

    private final JdbcTemplate jdbc;

    public UserRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public UserRow create(String username, String email, String passwordHash, String role) {
        String normalizedEmail = normalizeEmail(email);
        Long id = jdbc.queryForObject(
                """
                INSERT INTO users (username, email, password_hash, role)
                VALUES (?, ?, ?, ?)
                RETURNING id
                """,
                Long.class,
                username.trim(), normalizedEmail, passwordHash, role);
        return new UserRow(id, username.trim(), normalizedEmail, passwordHash, role);
    }

    public Optional<UserRow> findByEmail(String email) {
        List<UserRow> rows = jdbc.query(
                """
                SELECT id, username, email, password_hash, role
                FROM users
                WHERE LOWER(email) = LOWER(?)
                """,
                (rs, rowNum) -> new UserRow(
                        rs.getLong("id"),
                        rs.getString("username"),
                        rs.getString("email"),
                        rs.getString("password_hash"),
                        rs.getString("role")),
                normalizeEmail(email));
        return rows.stream().findFirst();
    }

    public Optional<UserRow> findById(long id) {
        List<UserRow> rows = jdbc.query(
                """
                SELECT id, username, email, password_hash, role
                FROM users
                WHERE id = ?
                """,
                (rs, rowNum) -> new UserRow(
                        rs.getLong("id"),
                        rs.getString("username"),
                        rs.getString("email"),
                        rs.getString("password_hash"),
                        rs.getString("role")),
                id);
        return rows.stream().findFirst();
    }

    public boolean existsByEmail(String email) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM users WHERE LOWER(email) = LOWER(?)",
                Integer.class,
                normalizeEmail(email));
        return count != null && count > 0;
    }

    public boolean existsByUsername(String username) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM users WHERE LOWER(username) = LOWER(?)",
                Integer.class,
                username.trim());
        return count != null && count > 0;
    }

    public static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
