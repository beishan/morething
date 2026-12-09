package com.morething.project;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.util.List;

@RestController
@RequestMapping("/api/v1/projects/{projectId}/requirements")
class ProjectRequirementController {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final RowMapper<Requirement> rowMapper;

    ProjectRequirementController(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
        this.rowMapper = (row, index) -> new Requirement(row.getString("id"), row.getString("title"),
                row.getString("description"), Priority.valueOf(row.getString("priority")),
                readCriteria(row.getString("criteria")), row.getInt("version"), row.getString("project_version_id"), row.getString("source_idea_id"), Status.valueOf(row.getString("status")));
    }

    @GetMapping
    List<Requirement> list(Principal principal, @PathVariable long projectId) {
        long ownerId = ownerOf(principal, projectId);
        return jdbc.query("""
                SELECT id, title, description, priority, criteria, version, project_version_id, source_idea_id, status
                FROM project_requirement WHERE owner_id = ? AND project_id = ? ORDER BY id
                """, rowMapper, ownerId, projectId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Requirement create(Principal principal, @PathVariable long projectId, @RequestBody Input input) {
        long ownerId = ownerOf(principal, projectId);
        Input checked = check(input);
        checkVersion(ownerId, projectId, checked.projectVersionId());
        List<Criterion> criteria = checked.criteria().stream()
                .map(item -> new Criterion(item.text(), false)).toList();
        return jdbc.queryForObject("""
                INSERT INTO project_requirement (owner_id, project_id, title, description, priority, criteria, project_version_id)
                VALUES (?, ?, ?, ?, ?, CAST(? AS jsonb), ?)
                RETURNING id, title, description, priority, criteria, version, project_version_id, source_idea_id, status
                """, rowMapper, ownerId, projectId, checked.title(), checked.description(),
                checked.priority().name(), writeCriteria(criteria), checked.projectVersionId());
    }

    @PostMapping("/from-idea/{ideaId}")
    @Transactional
    public Requirement fromIdea(Principal principal, @PathVariable long projectId,
                                @PathVariable long ideaId, @RequestBody Conversion input) {
        long ownerId = ownerOf(principal, projectId);
        String title = checkedText(input.title(), 160, true);
        Source source = jdbc.query("""
                SELECT project_id, content FROM idea WHERE owner_id = ? AND id = ? FOR UPDATE
                """, (row, index) -> new Source(row.getObject("project_id", Long.class), row.getString("content")),
                ownerId, ideaId).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));

        var existing = jdbc.query("""
                SELECT id, title, description, priority, criteria, version, project_version_id, source_idea_id, status
                FROM project_requirement WHERE owner_id = ? AND project_id = ? AND source_idea_id = ?
                """, rowMapper, ownerId, projectId, ideaId);
        if (!existing.isEmpty()) {
            return existing.getFirst();
        }
        if (source.projectId() == null || source.projectId() != projectId) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }

        Requirement converted = jdbc.queryForObject("""
                INSERT INTO project_requirement (owner_id, project_id, title, description, priority, criteria, source_idea_id)
                VALUES (?, ?, ?, ?, 'REQUIRED', '[]'::jsonb, ?)
                RETURNING id, title, description, priority, criteria, version, project_version_id, source_idea_id, status
                """, rowMapper, ownerId, projectId, title, source.content(), ideaId);
        jdbc.update("UPDATE idea SET status = 'ADOPTED', updated_at = now() WHERE owner_id = ? AND id = ?",
                ownerId, ideaId);
        return converted;
    }

    @PutMapping("/{requirementId}")
    Requirement update(Principal principal, @PathVariable long projectId,
                       @PathVariable long requirementId, @RequestBody Input input) {
        long ownerId = ownerOf(principal, projectId);
        Input checked = check(input);
        checkVersion(ownerId, projectId, checked.projectVersionId());
        if (checked.version() == null || checked.version() < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        boolean pending = checked.criteria().stream().anyMatch(item -> !item.passed());
        if (checked.status() == Status.DONE && pending) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Acceptance criteria are pending");
        }
        String status = checked.status() == null ? null : checked.status().name();
        var updated = jdbc.query("""
                UPDATE project_requirement
                SET title = ?, description = ?, priority = ?, criteria = CAST(? AS jsonb),
                    project_version_id = ?,
                    status = COALESCE(?, CASE WHEN status = 'DONE' AND ? THEN 'REVIEW' ELSE status END),
                    version = version + 1, updated_at = now()
                WHERE owner_id = ? AND project_id = ? AND id = ? AND version = ?
                RETURNING id, title, description, priority, criteria, version, project_version_id, source_idea_id, status
                """, rowMapper, checked.title(), checked.description(), checked.priority().name(),
                writeCriteria(checked.criteria()), checked.projectVersionId(), status, pending,
                ownerId, projectId, requirementId, checked.version());
        if (!updated.isEmpty()) {
            return updated.getFirst();
        }
        boolean exists = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM project_requirement
                WHERE owner_id = ? AND project_id = ? AND id = ?)
                """, Boolean.class, ownerId, projectId, requirementId));
        throw new ResponseStatusException(exists ? HttpStatus.CONFLICT : HttpStatus.NOT_FOUND);
    }

    private long ownerOf(Principal principal, long projectId) {
        return jdbc.query("""
                SELECT p.owner_id FROM project p JOIN sys_user u ON u.id = p.owner_id
                WHERE p.id = ? AND u.username = ? AND u.enabled
                """, (row, index) -> row.getLong("owner_id"), projectId, principal.getName())
                .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private void checkVersion(long ownerId, long projectId, Long versionId) {
        if (versionId == null) return;
        boolean exists = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM project_version
                WHERE owner_id = ? AND project_id = ? AND id = ?)
                """, Boolean.class, ownerId, projectId, versionId));
        if (!exists) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    private Input check(Input input) {
        String title = checkedText(input.title(), 160, true);
        String description = checkedText(input.description(), 10_000, false);
        if (input.priority() == null || input.criteria() == null || input.criteria().size() > 40) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        List<Criterion> criteria = input.criteria().stream().map(item -> {
            if (item == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            return new Criterion(checkedText(item.text(), 500, true), item.passed());
        }).toList();
        return new Input(title, description, input.priority(), criteria, input.version(), input.projectVersionId(), input.status());
    }

    private static String checkedText(String input, int max, boolean required) {
        String text = input == null ? "" : input.strip();
        if ((required && text.isEmpty()) || text.length() > max || text.indexOf(0) >= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return text;
    }

    private List<Criterion> readCriteria(String raw) {
        try {
            return json.readValue(raw, new TypeReference<List<Criterion>>() {});
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Invalid stored requirement criteria", exception);
        }
    }

    private String writeCriteria(List<Criterion> criteria) {
        try {
            return json.writeValueAsString(criteria);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot serialize requirement criteria", exception);
        }
    }

    enum Status { DRAFT, PLANNED, ACTIVE, REVIEW, DONE, SHELVED, CANCELLED }
    enum Priority { REQUIRED, IMPORTANT, OPTIONAL }
    record Conversion(String title) {}
    private record Source(Long projectId, String content) {}
    record Criterion(String text, boolean passed) {}
    record Input(String title, String description, Priority priority, List<Criterion> criteria, Integer version, Long projectVersionId, Status status) {}
    record Requirement(String id, String title, String description, Priority priority,
                       List<Criterion> criteria, int version, String projectVersionId, String sourceIdeaId, Status status) {}
}
