package com.morething.resource;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.security.Principal;
import java.util.List;

@RestController
@RequestMapping("/api/v1/resources")
class TechnicalResourceController {
    private static final RowMapper<TechnicalResource> RESOURCE_ROW = (row, index) -> new TechnicalResource(
            row.getString("id"), row.getString("title"), Kind.valueOf(row.getString("kind")),
            row.getString("model"), row.getString("content"), row.getString("source_url"));

    private final JdbcTemplate jdbc;

    TechnicalResourceController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping
    List<TechnicalResource> list(Principal principal, @RequestParam(defaultValue = "") String keyword,
                                 @RequestParam(required = false) Kind kind,
                                 @RequestParam(required = false) Long componentId,
                                 @RequestParam(defaultValue = "9223372036854775807") long before) {
        long ownerId = owner(principal);
        if (componentId != null) checkComponent(ownerId, componentId);
        String kindName = kind == null ? null : kind.name();
        return jdbc.query("""
                SELECT r.id, r.title, r.kind, r.model, r.content, r.source_url
                FROM technical_resource r WHERE r.owner_id = ? AND r.id < ?
                    AND (CAST(? AS text) IS NULL OR r.kind = ?)
                    AND (CAST(? AS bigint) IS NULL OR EXISTS (
                        SELECT 1 FROM component_resource c
                        WHERE c.owner_id = r.owner_id AND c.resource_id = r.id AND c.component_id = ?
                    ))
                    AND strpos(lower(concat_ws(' ', r.title, r.model, r.content)), lower(?)) > 0
                ORDER BY r.id DESC LIMIT 21
                """, RESOURCE_ROW, ownerId, before, kindName, kindName, componentId, componentId,
                text(keyword, 160, false));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    TechnicalResource create(Principal principal, @RequestBody Input input) {
        Input checked = check(input);
        return jdbc.queryForObject("""
                INSERT INTO technical_resource (owner_id, title, kind, model, content, source_url)
                VALUES (?, ?, ?, ?, ?, ?) RETURNING id, title, kind, model, content, source_url
                """, RESOURCE_ROW, owner(principal), checked.title(), checked.kind().name(),
                checked.model(), checked.content(), checked.sourceUrl());
    }

    @PutMapping("/{id}")
    TechnicalResource update(Principal principal, @PathVariable long id, @RequestBody Input input) {
        Input checked = check(input);
        return jdbc.query("""
                UPDATE technical_resource SET title = ?, kind = ?, model = ?, content = ?, source_url = ?
                WHERE owner_id = ? AND id = ? RETURNING id, title, kind, model, content, source_url
                """, RESOURCE_ROW, checked.title(), checked.kind().name(), checked.model(), checked.content(),
                checked.sourceUrl(), owner(principal), id).stream().findFirst()
                .orElseThrow(TechnicalResourceController::missing);
    }

    @PutMapping("/{id}/components/{componentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void link(Principal principal, @PathVariable long id, @PathVariable long componentId) {
        long ownerId = owner(principal);
        checkComponent(ownerId, componentId);
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM technical_resource WHERE owner_id = ? AND id = ?)
                """, Boolean.class, ownerId, id))) {
            throw missing();
        }
        jdbc.update("""
                INSERT INTO component_resource (owner_id, component_id, resource_id)
                VALUES (?, ?, ?) ON CONFLICT DO NOTHING
                """, ownerId, componentId, id);
    }

    @DeleteMapping("/{id}/components/{componentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void unlink(Principal principal, @PathVariable long id, @PathVariable long componentId) {
        long ownerId = owner(principal);
        checkComponent(ownerId, componentId);
        jdbc.update("""
                DELETE FROM component_resource WHERE owner_id = ? AND component_id = ? AND resource_id = ?
                """, ownerId, componentId, id);
    }

    private void checkComponent(long ownerId, long componentId) {
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM component WHERE owner_id = ? AND id = ?)
                """, Boolean.class, ownerId, componentId))) {
            throw missing();
        }
    }

    private long owner(Principal principal) {
        return jdbc.query("SELECT id FROM sys_user WHERE username = ? AND enabled",
                (row, index) -> row.getLong("id"), principal.getName()).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    }

    private static Input check(Input input) {
        if (input.kind() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return new Input(text(input.title(), 160, true), input.kind(), text(input.model(), 160, false),
                text(input.content(), 30_000, false), sourceUrl(text(input.sourceUrl(), 2048, false)));
    }

    private static String sourceUrl(String url) {
        if (url.isEmpty()) return url;
        try {
            URI uri = URI.create(url);
            if (uri.getHost() != null && ("http".equalsIgnoreCase(uri.getScheme())
                    || "https".equalsIgnoreCase(uri.getScheme())) && uri.getRawUserInfo() == null) {
                return url;
            }
        } catch (IllegalArgumentException ignored) {
            // Reject malformed and unsupported links uniformly.
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid source URL");
    }

    private static String text(String input, int max, boolean required) {
        String value = input == null ? "" : input.strip();
        if ((required && value.isEmpty()) || value.length() > max || value.indexOf(0) >= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return value;
    }

    private static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    enum Kind { NOTE, DIMENSIONS, PINOUT, DATASHEET, REFERENCE_MODEL, PHOTOS }
    record Input(String title, Kind kind, String model, String content, String sourceUrl) {}
    record TechnicalResource(String id, String title, Kind kind, String model, String content, String sourceUrl) {}
}
