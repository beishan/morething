package com.morething.project;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/v1/projects/{projectId}/versions")
class ProjectVersionController {
    private static final RowMapper<Version> VERSION_ROW = (row, index) -> new Version(
            row.getString("id"), row.getString("name"), row.getObject("target_date", LocalDate.class),
            row.getString("notes"), Status.valueOf(row.getString("status")),
            row.getObject("released_at", OffsetDateTime.class));

    private final JdbcTemplate jdbc;

    ProjectVersionController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping
    List<Version> list(Principal principal, @PathVariable long projectId) {
        long ownerId = ownerOf(principal, projectId);
        return jdbc.query("""
                SELECT id, name, target_date, notes, status, released_at
                FROM project_version WHERE owner_id = ? AND project_id = ?
                ORDER BY target_date NULLS LAST, id
                """, VERSION_ROW, ownerId, projectId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Version create(Principal principal, @PathVariable long projectId, @RequestBody Input input) {
        long ownerId = ownerOf(principal, projectId);
        Input checked = check(input);
        try {
            return jdbc.queryForObject("""
                    INSERT INTO project_version (owner_id, project_id, name, target_date, notes)
                    VALUES (?, ?, ?, ?, ?)
                    RETURNING id, name, target_date, notes, status, released_at
                    """, VERSION_ROW, ownerId, projectId, checked.name(), checked.targetDate(), checked.notes());
        } catch (DuplicateKeyException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Version name already exists");
        }
    }

    @PutMapping("/{versionId}")
    Version update(Principal principal, @PathVariable long projectId, @PathVariable long versionId,
                   @RequestBody Input input) {
        long ownerId = ownerOf(principal, projectId);
        Input checked = check(input);
        if (checked.status() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        try {
            return jdbc.query("""
                    UPDATE project_version SET name = ?, target_date = ?, notes = ?, status = ?,
                        released_at = CASE WHEN ? = 'RELEASED' THEN COALESCE(released_at, now()) END
                    WHERE owner_id = ? AND project_id = ? AND id = ?
                    RETURNING id, name, target_date, notes, status, released_at
                    """, VERSION_ROW, checked.name(), checked.targetDate(), checked.notes(), checked.status().name(),
                    checked.status().name(), ownerId, projectId, versionId).stream().findFirst()
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        } catch (DuplicateKeyException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Version name already exists");
        }
    }

    private long ownerOf(Principal principal, long projectId) {
        return jdbc.query("""
                SELECT p.owner_id FROM project p JOIN sys_user u ON u.id = p.owner_id
                WHERE p.id = ? AND u.username = ? AND u.enabled
                """, (row, index) -> row.getLong("owner_id"), projectId, principal.getName())
                .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private static Input check(Input input) {
        String name = input.name() == null ? "" : input.name().strip();
        String notes = input.notes() == null ? "" : input.notes().strip();
        if (name.isEmpty() || name.length() > 80 || notes.length() > 10_000
                || name.indexOf(0) >= 0 || notes.indexOf(0) >= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return new Input(name, input.targetDate(), notes, input.status());
    }

    enum Status { PLANNED, RELEASED }
    record Input(String name, LocalDate targetDate, String notes, Status status) {}
    record Version(String id, String name, LocalDate targetDate, String notes, Status status, OffsetDateTime releasedAt) {}
}
