package com.morething.inventory;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/vision")
class VisionController {
    private final JdbcTemplate jdbc;
    private final VisionClient client;

    VisionController(JdbcTemplate jdbc, VisionClient client) {
        this.jdbc = jdbc;
        this.client = client;
    }

    private long owner(Principal principal) {
        return jdbc.query("SELECT id FROM sys_user WHERE username = ? AND enabled",
                (r, i) -> r.getLong(1), principal.getName()).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    }

    @GetMapping
    Settings settings(Principal principal) {
        return load(owner(principal));
    }

    private Settings load(long owner) {
        List<String> models = client.models();
        String destination = client.destination();
        Settings defaults = new Settings(destination, models, models.isEmpty() ? "" : models.getFirst(), 3, false, null);
        if (models.isEmpty()) return defaults;
        return jdbc.query("""
                SELECT model, page_limit, enabled, revision FROM account_vision_settings
                WHERE owner_id = ? AND destination = ?
                """, (r, i) -> new Settings(destination, models, r.getString(1), r.getInt(2), r.getBoolean(3),
                r.getObject(4, UUID.class)), owner, destination).stream()
                .filter(s -> models.contains(s.model())).findFirst().orElse(defaults);
    }

    @PutMapping
    Settings save(Principal principal, @RequestBody Preference input) {
        long owner = owner(principal);
        if (input.model() == null || !client.models().contains(input.model()) || input.pageLimit() < 1
                || input.pageLimit() > 10 || !client.destination().equals(input.destination())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        jdbc.update("""
                INSERT INTO account_vision_settings(owner_id, destination, model, page_limit, enabled, revision)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT(owner_id) DO UPDATE SET destination = excluded.destination, model = excluded.model,
                    page_limit = excluded.page_limit, enabled = excluded.enabled, revision = excluded.revision
                """, owner, input.destination(), input.model(), input.pageLimit(), input.enabled(), UUID.randomUUID());
        return load(owner);
    }

    @DeleteMapping
    Settings reset(Principal principal) {
        long owner = owner(principal);
        jdbc.update("DELETE FROM account_vision_settings WHERE owner_id = ?", owner);
        return load(owner);
    }

    @PostMapping("/test")
    ProbeResult test(Principal principal, @RequestBody Probe input) {
        long owner = owner(principal);
        if (input.model() == null || !client.models().contains(input.model())
                || !client.destination().equals(input.destination())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        long start = System.nanoTime();
        boolean matched = client.test(owner, input.model());
        return new ProbeResult(matched, (System.nanoTime() - start) / 1_000_000);
    }

    record Probe(String destination, String model) {}
    record ProbeResult(boolean matched, long elapsedMs) {}

    @PostMapping("/page")
    Prediction recognize(Principal principal, @RequestPart("input") Page input,
                         @RequestPart("image") MultipartFile image) {
        long owner = owner(principal);
        Settings settings = load(owner);
        if (!settings.enabled() || !settings.revision().equals(input.revision())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        if (input.page() < 1 || input.page() > 100000 || input.ordinal() < 1 || input.ordinal() > settings.pageLimit()
                || input.lines() == null || input.lines().size() > 500
                || input.lines().stream().anyMatch(l -> l == null || l.length() > 500 || l.contains("\0"))
                || input.lines().stream().mapToInt(String::length).sum() > 60000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return new Prediction(client.recognize(owner, settings.model(), input.page(), input.lines(), image, input.product()));
    }

    record Settings(String destination, List<String> models, String model, int pageLimit, boolean enabled, UUID revision) {}
    record Preference(String destination, String model, int pageLimit, boolean enabled) {}
    record Page(UUID revision, int page, int ordinal, List<String> lines, boolean product) {}
    record Prediction(String result) {}
}
