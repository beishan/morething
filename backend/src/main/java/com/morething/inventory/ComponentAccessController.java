package com.morething.inventory;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.Principal;
import java.security.SecureRandom;
import java.util.HexFormat;

@RestController
@RequestMapping("/api/v1")
class ComponentAccessController {
    private final JdbcTemplate jdbc;
    private final ComponentCatalog catalog;
    private final SecureRandom random = new SecureRandom();

    private final ComponentFinder finder;

    ComponentAccessController(JdbcTemplate jdbc, ComponentCatalog catalog, ComponentFinder finder) {
        this.finder = finder;
        this.jdbc = jdbc;
        this.catalog = catalog;
    }

    @PostMapping("/component-access")
    Token issue(Principal principal) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = HexFormat.of().formatHex(bytes);
        int count = jdbc.update("""
                INSERT INTO component_access (owner_id, token_hash, expires_at)
                SELECT id, ?, now() + interval '30 days' FROM sys_user WHERE username = ? AND enabled
                ON CONFLICT (owner_id) DO UPDATE SET token_hash = excluded.token_hash, expires_at = excluded.expires_at
                """, hash(token), principal.getName());
        if (count != 1) throw unauthorized();
        return new Token(token);
    }

    @DeleteMapping("/component-access")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void revoke(Principal principal) {
        jdbc.update("""
                DELETE FROM component_access WHERE owner_id IN
                    (SELECT id FROM sys_user WHERE username = ? AND enabled)
                """, principal.getName());
    }

    @GetMapping("/codex/components")
    ComponentCatalog.Page<InventoryController.Component> search(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(defaultValue = "") String keyword,
            @RequestParam(defaultValue = "9223372036854775807") long before,
            @RequestParam(defaultValue = "false") boolean lowStock) {
        return ComponentCatalog.page(catalog.search(owner(authorization), keyword, before, lowStock),
                InventoryController.Component::id);
    }

    @GetMapping("/codex/components/filter")
    ComponentFinder.Results filter(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(defaultValue = "") String keyword,
            @RequestParam(name = "package", defaultValue = "") String packageType,
            @RequestParam(defaultValue = "0") int minStock,
            @RequestParam(name = "param", required = false) java.util.List<String> parameters,
            @RequestParam(required = false) Long source,
            @RequestParam(defaultValue = "9223372036854775807") long before) {
        return finder.find(owner(authorization), keyword, packageType, minStock,
                parameters == null ? java.util.List.of() : parameters, source, before);
    }

    @GetMapping("/codex/components/{id}")
    ComponentCatalog.Detail detail(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @PathVariable long id, @RequestParam(defaultValue = "9223372036854775807") long before) {
        return catalog.detail(owner(authorization), id, before);
    }

    // Avoid an anonymous /error dispatch obscuring 400 and 404 with a login challenge.
    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Void> failure(ResponseStatusException exception) {
        return ResponseEntity.status(exception.getStatusCode()).build();
    }

    private long owner(String header) {
        if (header == null || !header.matches("Bearer [a-f0-9]{64}")) throw unauthorized();
        return jdbc.query("""
                SELECT u.id FROM component_access a JOIN sys_user u ON u.id = a.owner_id
                WHERE a.token_hash = ? AND a.expires_at > now() AND u.enabled
                """, (row, index) -> row.getLong(1), hash(header.substring(7))).stream()
                .findFirst().orElseThrow(ComponentAccessController::unauthorized);
    }

    private static byte[] hash(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static ResponseStatusException unauthorized() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }

    record Token(String token) {}
}
