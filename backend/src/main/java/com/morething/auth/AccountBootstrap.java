package com.morething.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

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
        String problem = BootstrapCredentials.problem(username, password);
        if (problem != null) throw new IllegalStateException(problem);
        jdbc.update("INSERT INTO sys_user (username, display_name, password_hash) VALUES (?, ?, ?)",
                username, username, encoder.encode(password));
    }
}
