package com.morething.project;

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
@RequestMapping("/api/v1/projects/{projectId}/tasks")
class ProjectTaskController {
    private static final RowMapper<Task> TASK_ROW = (row, index) -> new Task(
            row.getString("id"), row.getString("title"), row.getObject("due_date", LocalDate.class),
            Status.valueOf(row.getString("status")), row.getObject("completed_at", OffsetDateTime.class), row.getString("requirement_id"), row.getObject("start_date", LocalDate.class));

    private final JdbcTemplate jdbc;

    ProjectTaskController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping
    List<Task> list(Principal principal, @PathVariable long projectId) {
        long ownerId = projectOwner(principal, projectId);
        return jdbc.query("""
                SELECT id, title, due_date, status, completed_at, requirement_id, start_date FROM project_task
                WHERE owner_id = ? AND project_id = ?
                ORDER BY due_date NULLS LAST, id
                """, TASK_ROW, ownerId, projectId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Task create(Principal principal, @PathVariable long projectId, @RequestBody TaskInput input) {
        String title = checkedTitle(input);
        long ownerId = projectOwner(principal, projectId);
        checkRequirement(ownerId, projectId, input.requirementId());
        return jdbc.queryForObject("""
                INSERT INTO project_task (owner_id, project_id, title, due_date, requirement_id, start_date)
                VALUES (?, ?, ?, ?, ?, ?) RETURNING id, title, due_date, status, completed_at, requirement_id, start_date
                """, TASK_ROW, ownerId, projectId, title, input.dueDate(), input.requirementId(), input.startDate());
    }

    @PutMapping("/{taskId}")
    Task update(Principal principal, @PathVariable long projectId, @PathVariable long taskId,
                @RequestBody TaskInput input) {
        String title = checkedTitle(input);
        if (input.status() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        long ownerId = projectOwner(principal, projectId);
        checkRequirement(ownerId, projectId, input.requirementId());
        return jdbc.query("""
                UPDATE project_task SET title = ?, due_date = ?, requirement_id = ?, start_date = ?, status = ?, updated_at = now(),
                    completed_at = CASE WHEN ? = 'DONE' THEN COALESCE(completed_at, now()) END
                WHERE owner_id = ? AND project_id = ? AND id = ?
                RETURNING id, title, due_date, status, completed_at, requirement_id, start_date
                """, TASK_ROW, title, input.dueDate(), input.requirementId(), input.startDate(), input.status().name(), input.status().name(),
                ownerId, projectId, taskId).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @PatchMapping("/{taskId}/status")
    Task move(Principal principal, @PathVariable long projectId, @PathVariable long taskId,
              @RequestBody StatusMove input) {
        if (input.status() == null || input.from() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        long ownerId = projectOwner(principal, projectId);
        var moved = jdbc.query("""
                UPDATE project_task SET status = ?, updated_at = now(),
                    completed_at = CASE WHEN ? = 'DONE' THEN COALESCE(completed_at, now()) END
                WHERE owner_id = ? AND project_id = ? AND id = ? AND status IN (?, ?)
                RETURNING id, title, due_date, status, completed_at, requirement_id, start_date
                """, TASK_ROW, input.status().name(), input.status().name(), ownerId, projectId, taskId,
                input.from().name(), input.status().name());
        if (!moved.isEmpty()) {
            return moved.getFirst();
        }
        boolean exists = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM project_task WHERE owner_id = ? AND project_id = ? AND id = ?)
                """, Boolean.class, ownerId, projectId, taskId));
        throw new ResponseStatusException(exists ? HttpStatus.CONFLICT : HttpStatus.NOT_FOUND);
    }

    private long projectOwner(Principal principal, long projectId) {
        return jdbc.query("""
                SELECT p.owner_id FROM project p JOIN sys_user u ON u.id = p.owner_id
                WHERE p.id = ? AND u.username = ? AND u.enabled
                """, (row, index) -> row.getLong("owner_id"), projectId, principal.getName())
                .stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private void checkRequirement(long ownerId, long projectId, Long requirementId) {
        if (requirementId == null) {
            return;
        }
        boolean exists = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM project_requirement
                WHERE owner_id = ? AND project_id = ? AND id = ?)
                """, Boolean.class, ownerId, projectId, requirementId));
        if (!exists) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    private static String checkedTitle(TaskInput input) {
        String title = input.title() == null ? "" : input.title().strip();
        if (title.isEmpty() || title.length() > 160 || title.indexOf(0) >= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        if (input.startDate() != null && input.dueDate() != null
                && input.startDate().isAfter(input.dueDate())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Start date is after due date");
        }
        return title;
    }

    enum Status { TODO, ACTIVE, BLOCKED, DONE, CANCELLED }
    record StatusMove(Status from, Status status) {}
    record TaskInput(String title, LocalDate dueDate, Status status, Long requirementId, LocalDate startDate) {}
    record Task(String id, String title, LocalDate dueDate, Status status, OffsetDateTime completedAt, String requirementId, LocalDate startDate) {}
}
