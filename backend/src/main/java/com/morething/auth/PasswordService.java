package com.morething.auth;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
class PasswordService {
    private final JdbcTemplate jdbc;
    private final PasswordEncoder encoder;

    PasswordService(JdbcTemplate jdbc, PasswordEncoder encoder) {
        this.jdbc = jdbc;
        this.encoder = encoder;
    }

    boolean change(String username, String currentPassword, String newPassword) {
        String hash = jdbc.queryForList(
                "SELECT password_hash FROM sys_user WHERE username = ? AND enabled", String.class, username)
                .stream().findFirst().orElse(null);
        if (hash == null || !encoder.matches(currentPassword, hash)) {
            return false;
        }
        // Only replace the hash we verified, even if another session changed it meanwhile.
        return jdbc.update("""
                UPDATE sys_user SET password_hash = ?
                WHERE username = ? AND enabled AND password_hash = ?
                """, encoder.encode(newPassword), username, hash) == 1;
    }
}
