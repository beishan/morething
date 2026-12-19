package com.morething.project;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/v1")
class ProjectController {
    private static final RowMapper<Project> PROJECT_ROW = (row, index) -> new Project(
            row.getString("id"), row.getString("name"), row.getString("background"),
            Status.valueOf(row.getString("status")), row.getString("source_idea_id"),
            row.getString("source_content"), row.getString("goal"), row.getObject("planned_start", LocalDate.class),
            row.getObject("planned_end", LocalDate.class), row.getString("pause_reason"), row.getString("resume_note"), row.getObject("archived_at", OffsetDateTime.class));

    private final ProjectCreation creation;
    private final JdbcTemplate jdbc;

    ProjectController(ProjectCreation creation, JdbcTemplate jdbc) {
        this.creation = creation;
        this.jdbc = jdbc;
    }

    @GetMapping("/projects/{id}")
    Project detail(Principal principal, @PathVariable long id) {
        return jdbc.query("""
                SELECT p.*, i.content AS source_content
                FROM project p JOIN sys_user u ON u.id = p.owner_id
                LEFT JOIN idea i ON i.owner_id = p.owner_id AND i.id = p.source_idea_id
                WHERE p.id = ? AND u.username = ? AND u.enabled
                """, PROJECT_ROW, id, principal.getName()).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @GetMapping("/projects")
    List<Project> list(Principal principal, @RequestParam(required = false) Long before,
                       @RequestParam(defaultValue = "false") boolean archived,
                       @RequestParam(defaultValue = "") String keyword) {
        String query = checkedText(keyword, 120);
        return jdbc.query("""
                SELECT p.id, p.name, p.background, p.status, p.source_idea_id, i.content AS source_content,
                    p.goal, p.planned_start, p.planned_end, p.pause_reason, p.resume_note, p.archived_at
                FROM project p JOIN sys_user u ON u.id = p.owner_id
                LEFT JOIN idea i ON i.owner_id = p.owner_id AND i.id = p.source_idea_id
                WHERE u.username = ? AND u.enabled AND p.id < ?
                    AND (p.archived_at IS NOT NULL) = ?
                    AND strpos(lower(p.name), lower(?)) > 0
                ORDER BY p.id DESC LIMIT 21
                """, PROJECT_ROW,
                principal.getName(), before == null ? Long.MAX_VALUE : before, archived, query);
    }

    @PostMapping("/projects")
    @ResponseStatus(HttpStatus.CREATED)
    Project create(Principal principal, @RequestBody Profile input) {
        Profile profile = checkedProfile(input);
        return jdbc.query("""
                INSERT INTO project (owner_id, name, background, goal, planned_start, planned_end)
                SELECT id, ?, ?, ?, ?, ? FROM sys_user WHERE username = ? AND enabled
                RETURNING id, name, background, status, source_idea_id, NULL AS source_content,
                    goal, planned_start, planned_end, pause_reason, resume_note, archived_at
                """, PROJECT_ROW, profile.name(), profile.background(), profile.goal(),
                profile.plannedStart(), profile.plannedEnd(), principal.getName())
                .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    }

    @PutMapping("/projects/{id}/profile")
    Project updateProfile(Principal principal, @PathVariable long id, @RequestBody Profile input) {
        Profile profile = checkedProfile(input);
        return jdbc.query("""
                UPDATE project p SET name = ?, goal = ?, planned_start = ?, planned_end = ?,
                    background = CASE WHEN p.source_idea_id IS NULL THEN ? ELSE p.background END,
                    updated_at = now()
                FROM sys_user u
                WHERE p.id = ? AND p.owner_id = u.id AND u.username = ? AND u.enabled
                RETURNING p.id, p.name, p.background, p.status, p.source_idea_id, p.goal,
                    p.planned_start, p.planned_end, p.pause_reason, p.resume_note, p.archived_at,
                    (SELECT i.content FROM idea i WHERE i.id = p.source_idea_id
                        AND i.owner_id = p.owner_id) AS source_content
                """, PROJECT_ROW, profile.name(), profile.goal(), profile.plannedStart(), profile.plannedEnd(),
                profile.background(), id, principal.getName()).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private static Profile checkedProfile(Profile input) {
        if (input.plannedStart() != null && input.plannedEnd() != null
                && input.plannedStart().isAfter(input.plannedEnd())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Start date is after end date");
        }
        return new Profile(checkedName(input.name()), checkedText(input.background(), 10_000),
                checkedText(input.goal(), 4_000), input.plannedStart(), input.plannedEnd());
    }

    private static String checkedText(String input, int limit) {
        String text = input == null ? "" : input.strip();
        if (text.length() > limit || text.indexOf(0) >= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return text;
    }

    private static String checkedName(String input) {
        String name = checkedText(input, 120);
        if (name.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return name;
    }

    @PostMapping("/ideas/{id}/project")
    String convert(Principal principal, @PathVariable long id, @RequestBody Conversion input) {
        return creation.fromIdea(principal.getName(), id, checkedName(input.name()));
    }

    @PutMapping("/projects/{id}/archive")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void archive(Principal principal, @PathVariable long id, @RequestBody ArchiveChange input) {
        if (input.archived() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        int count = jdbc.update("""
                UPDATE project p
                SET archived_at = CASE WHEN ? THEN COALESCE(p.archived_at, now()) END
                FROM sys_user u
                WHERE p.id = ? AND p.owner_id = u.id AND u.username = ? AND u.enabled
                """, input.archived(), id, principal.getName());
        if (count == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    @PutMapping("/projects/{id}/status")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void changeStatus(Principal principal, @PathVariable long id, @RequestBody StatusChange input) {
        if (input.status() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        String pauseReason = checkedText(input.pauseReason(), 1000);
        String resumeNote = checkedText(input.resumeNote(), 1000);
        int count;
        if (input.status() == Status.PAUSED) {
            count = jdbc.update("""
                    WITH paused AS (
                        UPDATE project p
                        SET status = 'PAUSED', pause_reason = ?, resume_note = ?, updated_at = now()
                        FROM sys_user u
                        WHERE p.id = ? AND p.owner_id = u.id AND u.username = ? AND u.enabled
                        RETURNING p.id, p.owner_id, p.pause_reason, p.resume_note,
                            (CURRENT_TIMESTAMP AT TIME ZONE u.time_zone)::date AS log_date
                    )
                    INSERT INTO project_log (owner_id, project_id, occurred_on, kind, content, next_step)
                    SELECT owner_id, id, log_date, 'PROGRESS',
                        CASE WHEN pause_reason = '' THEN '项目已暂停' ELSE '暂停原因　' || pause_reason END,
                        resume_note
                    FROM paused
                    """, pauseReason, resumeNote, id, principal.getName());
        } else {
            count = jdbc.update("""
                    UPDATE project p SET status = ?, updated_at = now()
                    FROM sys_user u
                    WHERE p.id = ? AND p.owner_id = u.id AND u.username = ? AND u.enabled
                    """, input.status().name(), id, principal.getName());
        }
        if (count == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    enum Status { PLANNED, ACTIVE, PAUSED, COMPLETED }
    record ArchiveChange(Boolean archived) {}
    record Conversion(String name) {}
    record StatusChange(Status status, String pauseReason, String resumeNote) {}
    record Profile(String name, String background, String goal, LocalDate plannedStart, LocalDate plannedEnd) {}
    record Project(String id, String name, String background, Status status,
                   String sourceIdeaId, String sourceContent, String goal, LocalDate plannedStart, LocalDate plannedEnd,
                   String pauseReason, String resumeNote, OffsetDateTime archivedAt) {}
}

@Service
class ProjectCreation {
    private final JdbcTemplate jdbc;

    ProjectCreation(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public String fromIdea(String username, long ideaId, String name) {
        Source source = jdbc.query("""
                SELECT i.owner_id, i.content
                FROM idea i JOIN sys_user u ON u.id = i.owner_id
                WHERE i.id = ? AND u.username = ? AND u.enabled
                FOR UPDATE OF i
                """, (row, index) -> new Source(row.getLong("owner_id"), row.getString("content")),
                ideaId, username).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));

        List<String> existing = jdbc.query("""
                SELECT id FROM project WHERE owner_id = ? AND source_idea_id = ?
                """, (row, index) -> row.getString("id"), source.ownerId(), ideaId);
        if (!existing.isEmpty()) {
            return existing.getFirst();
        }

        String projectId = jdbc.queryForObject("""
                INSERT INTO project (owner_id, source_idea_id, name, background)
                VALUES (?, ?, ?, ?) RETURNING id
                """, String.class, source.ownerId(), ideaId, name, source.content());
        jdbc.update("UPDATE idea SET status = 'ADOPTED', updated_at = now() WHERE id = ?", ideaId);
        return projectId;
    }

    private record Source(long ownerId, String content) {}
}
