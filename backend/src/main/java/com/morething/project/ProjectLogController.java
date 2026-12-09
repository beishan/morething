package com.morething.project;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/v1/projects/{projectId}/logs")
class ProjectLogController {
    private static final RowMapper<Entry> ENTRY_ROW = (row, index) -> new Entry(
            row.getString("id"), row.getObject("occurred_on", LocalDate.class),
            Kind.valueOf(row.getString("kind")), row.getString("content"), row.getString("next_step"));

    private final JdbcTemplate jdbc;

    ProjectLogController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping
    List<Entry> list(Principal principal, @PathVariable long projectId,
                     @RequestParam(required = false) LocalDate beforeDate,
                     @RequestParam(required = false) Long beforeId) {
        if ((beforeDate == null) != (beforeId == null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        long ownerId = projectOwner(principal, projectId);
        if (beforeDate == null) {
            return jdbc.query("""
                    SELECT id, occurred_on, kind, content, next_step
                    FROM project_log WHERE owner_id = ? AND project_id = ?
                    ORDER BY occurred_on DESC, id DESC LIMIT 21
                    """, ENTRY_ROW, ownerId, projectId);
        }
        return jdbc.query("""
                SELECT id, occurred_on, kind, content, next_step
                FROM project_log WHERE owner_id = ? AND project_id = ?
                    AND (occurred_on, id) < (?, ?)
                ORDER BY occurred_on DESC, id DESC LIMIT 21
                """, ENTRY_ROW, ownerId, projectId, beforeDate, beforeId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Entry create(Principal principal, @PathVariable long projectId, @RequestBody Input input) {
        long ownerId = projectOwner(principal, projectId);
        String content = input.content() == null ? "" : input.content().strip();
        String nextStep = input.nextStep() == null ? "" : input.nextStep().strip();
        if (input.occurredOn() == null || input.occurredOn().getYear() < 1
                || input.occurredOn().getYear() > 9999 || input.kind() == null
                || content.isEmpty() || content.length() > 10_000 || nextStep.length() > 1_000
                || content.indexOf(0) >= 0 || nextStep.indexOf(0) >= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return jdbc.queryForObject("""
                INSERT INTO project_log (owner_id, project_id, occurred_on, kind, content, next_step)
                VALUES (?, ?, ?, ?, ?, ?) RETURNING id, occurred_on, kind, content, next_step
                """, ENTRY_ROW, ownerId, projectId, input.occurredOn(), input.kind().name(), content, nextStep);
    }

    private long projectOwner(Principal principal, long projectId) {
        return jdbc.query("""
                SELECT p.owner_id FROM project p JOIN sys_user u ON u.id = p.owner_id
                WHERE p.id = ? AND u.username = ? AND u.enabled
                """, (row, index) -> row.getLong("owner_id"), projectId, principal.getName())
                .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    enum Kind { NOTE, PROGRESS, ISSUE, DECISION, TEST, SUMMARY }
    record Input(LocalDate occurredOn, Kind kind, String content, String nextStep) {}
    record Entry(String id, LocalDate occurredOn, Kind kind, String content, String nextStep) {}
}
