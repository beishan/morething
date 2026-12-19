package com.morething.idea;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.time.OffsetDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/v1/ideas")
class IdeaController {
    private static final RowMapper<Idea> IDEA_ROW = (row, index) -> new Idea(
            row.getString("id"), row.getString("content"), Status.valueOf(row.getString("status")),
            row.getObject("created_at", OffsetDateTime.class));

    private final JdbcTemplate jdbc;

    IdeaController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/{id}")
    Idea detail(Principal principal, @PathVariable long id) {
        return jdbc.query("""
                SELECT i.id, i.content, i.status, i.created_at
                FROM idea i JOIN sys_user u ON u.id = i.owner_id
                WHERE i.id = ? AND u.username = ? AND u.enabled
                """, IDEA_ROW, id, principal.getName()).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @GetMapping
    List<Idea> list(Principal principal, @RequestParam(defaultValue = "INBOX") Status status,
                    @RequestParam(defaultValue = "0") int offset,
                    @RequestParam(required = false) Long projectId) {
        if (offset < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return jdbc.query("""
                SELECT idea.id, idea.content, idea.status, idea.created_at
                FROM idea JOIN sys_user ON sys_user.id = idea.owner_id
                WHERE sys_user.username = ? AND sys_user.enabled AND idea.status = ?
                    AND idea.project_id IS NOT DISTINCT FROM CAST(? AS bigint)
                ORDER BY idea.created_at DESC, idea.id DESC
                LIMIT 21 OFFSET ?
                """, IDEA_ROW, principal.getName(), status.name(), projectId, offset);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Idea create(Principal principal, @RequestBody IdeaInput input) {
        String content = checkedContent(input);
        return jdbc.query("""
                INSERT INTO idea (owner_id, content, project_id)
                SELECT u.id, ?, CAST(? AS bigint) FROM sys_user u
                WHERE u.username = ? AND u.enabled
                    AND (CAST(? AS bigint) IS NULL OR EXISTS (
                        SELECT 1 FROM project p WHERE p.owner_id = u.id AND p.id = ?
                    ))
                RETURNING id, content, status, created_at
                """, IDEA_ROW, content, input.projectId(), principal.getName(), input.projectId(), input.projectId())
                .stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(input.projectId() == null ? HttpStatus.UNAUTHORIZED : HttpStatus.NOT_FOUND));
    }

    @PutMapping("/{id}")
    Idea update(Principal principal, @PathVariable long id, @RequestBody IdeaInput input) {
        String content = checkedContent(input);
        if (input.status() == null || input.status() == Status.ADOPTED) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return jdbc.query("""
                UPDATE idea SET content = ?,
                    status = CASE WHEN idea.status = 'ADOPTED' THEN idea.status ELSE ? END,
                    updated_at = now()
                FROM sys_user
                WHERE idea.id = ? AND idea.owner_id = sys_user.id
                    AND sys_user.username = ? AND sys_user.enabled
                RETURNING idea.id, idea.content, idea.status, idea.created_at
                """, IDEA_ROW, content, input.status().name(), id, principal.getName()).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @PutMapping("/{id}/unassign")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void unassign(Principal principal, @PathVariable long id) {
        int updated = jdbc.update("""
                UPDATE idea i SET project_id = NULL, updated_at = now()
                FROM sys_user u
                WHERE i.id = ? AND i.owner_id = u.id AND u.username = ? AND u.enabled
                """, id, principal.getName());
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    private static String checkedContent(IdeaInput input) {
        String content = input.content() == null ? "" : input.content().strip();
        if (content.isEmpty() || content.length() > 10_000 || content.indexOf(0) >= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return content;
    }

    enum Status { INBOX, SHELVED, DISCARDED, ADOPTED }
    record IdeaInput(String content, Status status, Long projectId) {}
    record Idea(String id, String content, Status status, OffsetDateTime createdAt) {}
}
