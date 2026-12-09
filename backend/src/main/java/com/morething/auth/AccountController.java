package com.morething.auth;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;

@RestController
class AccountController {
    private final JdbcTemplate jdbc;

    AccountController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/api/v1/auth/csrf")
    ResponseEntity<CsrfResponse> csrf(CsrfToken token) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new CsrfResponse(token.getHeaderName(), token.getToken()));
    }

    @GetMapping("/api/v1/me")
    ResponseEntity<Account> me(Principal principal) {
        return jdbc.query("""
                SELECT id, username, display_name, time_zone
                FROM sys_user WHERE username = ? AND enabled
                """, (row, index) -> new Account(Long.toString(row.getLong("id")),
                row.getString("username"), row.getString("display_name"), row.getString("time_zone")),
                principal.getName()).stream().findFirst()
                .map(account -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(account))
                .orElseGet(() -> ResponseEntity.status(401).build());
    }

    record CsrfResponse(String headerName, String token) {}
    record Account(String id, String username, String displayName, String timeZone) {}
}
