package com.morething.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;

@Component
class AccountBootstrap implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    private final PasswordEncoder encoder;
    private final String username;
    private final String password;

    AccountBootstrap(JdbcTemplate jdbc, PasswordEncoder encoder,
                     @Value("${MORETHING_BOOTSTRAP_USERNAME:}") String username,
                     @Value("${MORETHING_BOOTSTRAP_PASSWORD:}") String password) {
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.username = username;
        this.password = password;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments arguments) {
        if (username.isEmpty() && password.isEmpty()) {
            return;
        }
        jdbc.execute("LOCK TABLE sys_user IN SHARE ROW EXCLUSIVE MODE");
        if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM sys_user)", Boolean.class))) {
            return;
        }
        if (!username.matches("[A-Za-z0-9_.-]{3,64}") || password.length() < 12
                || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalStateException("Bootstrap requires a 3–64 character username and a password of at least 12 characters and at most 72 UTF-8 bytes");
        }
        jdbc.update("INSERT INTO sys_user (username, display_name, password_hash) VALUES (?, ?, ?)",
                username, username, encoder.encode(password));
    }
}
