package com.morething.project;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.time.LocalDate;
import java.util.List;

@RestController
class MyTasksController {
    private final JdbcTemplate jdbc;

    MyTasksController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    record TaskDetail(String id, String projectId, String projectName, String title,
                      LocalDate startDate, LocalDate dueDate, String status, String requirementId) {}

    @GetMapping("/api/v1/tasks/{id}")
    TaskDetail detail(Principal principal, @PathVariable long id) {
        return jdbc.query("""
                SELECT t.id, t.project_id, p.name, t.title, t.start_date, t.due_date, t.status, t.requirement_id
                FROM project_task t JOIN project p ON p.owner_id = t.owner_id AND p.id = t.project_id
                JOIN sys_user u ON u.id = t.owner_id
                WHERE t.id = ? AND u.username = ? AND u.enabled
                """, (row, index) -> new TaskDetail(row.getString("id"), row.getString("project_id"),
                row.getString("name"), row.getString("title"), row.getObject("start_date", LocalDate.class),
                row.getObject("due_date", LocalDate.class), row.getString("status"), row.getString("requirement_id")),
                id, principal.getName()).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @GetMapping("/api/v1/tasks")
    List<TaskSummary> list(Principal principal, @RequestParam(defaultValue = "TODAY") Window window,
                           @RequestParam(defaultValue = "0") int offset) {
        if (offset < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return jdbc.query(TASKS + window.predicate + """
                ORDER BY COALESCE(t.due_date, t.start_date) NULLS LAST, t.id
                LIMIT 21 OFFSET ?
                """, (row, index) -> new TaskSummary(row.getString("id"), row.getString("project_name"),
                row.getString("title"), row.getObject("start_date", LocalDate.class),
                row.getObject("due_date", LocalDate.class), row.getString("status")),
                principal.getName(), offset);
    }

    static final String TASKS = """
                WITH account AS (
                    SELECT id, (CURRENT_TIMESTAMP AT TIME ZONE time_zone)::date AS today
                    FROM sys_user WHERE username = ? AND enabled
                )
                SELECT t.id, p.name AS project_name, t.title, t.start_date, t.due_date, t.status
                FROM account a
                JOIN project_task t ON t.owner_id = a.id
                JOIN project p ON p.owner_id = t.owner_id AND p.id = t.project_id
                WHERE t.status IN ('TODO', 'ACTIVE', 'BLOCKED')
                    AND p.status IN ('PLANNED', 'ACTIVE') AND p.archived_at IS NULL
                    AND
                """;

    enum Window {
        TODAY("(t.start_date = a.today OR t.due_date = a.today)"),
        OVERDUE("(t.due_date < a.today)"),
        UPCOMING("(t.start_date BETWEEN a.today + 1 AND a.today + 7 OR t.due_date BETWEEN a.today + 1 AND a.today + 7)"),
        UNSCHEDULED("(t.start_date IS NULL AND t.due_date IS NULL)");

        final String predicate;

        Window(String predicate) {
            this.predicate = predicate + "\n";
        }
    }

    record TaskSummary(String id, String projectName, String title, LocalDate startDate,
                       LocalDate dueDate, String status) {}
}
