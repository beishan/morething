package com.morething.project;

import java.security.Principal;
import java.time.OffsetDateTime;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/dashboard")
class DashboardController {
    private final JdbcTemplate jdbc;

    DashboardController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/tasks")
    Page<Task> tasks(Principal user, @RequestParam(defaultValue = "0") int offset) {
        return page(user, offset, "SELECT *, count(*) OVER () AS total FROM (" + MyTasksController.TASKS + MyTasksController.Window.TODAY.predicate + """
                ) today ORDER BY COALESCE(due_date, start_date), id
                """, (rs, i) -> new Task(rs.getString("id"), rs.getString("title"),
                rs.getString("project_name"), rs.getString("status")));
    }

    @GetMapping("/projects")
    Page<Project> projects(Principal user, @RequestParam(defaultValue = "0") int offset) {
        return page(user, offset, """
                SELECT p.id, p.name, count(*) OVER () AS total,
                    count(t.id) AS tasks, count(t.id) FILTER (WHERE t.status = 'DONE') AS done
                FROM project p JOIN sys_user u ON p.owner_id = u.id
                LEFT JOIN project_task t ON t.owner_id = p.owner_id AND t.project_id = p.id
                    AND t.status <> 'CANCELLED'
                WHERE u.username = ? AND u.enabled AND p.status = 'ACTIVE' AND p.archived_at IS NULL
                GROUP BY p.id ORDER BY p.updated_at DESC, p.id DESC
                """, (rs, i) -> new Project(rs.getString("id"), rs.getString("name"),
                rs.getLong("tasks"), rs.getLong("done")));
    }

    @GetMapping("/ideas")
    Page<Idea> ideas(Principal user, @RequestParam(defaultValue = "0") int offset) {
        return page(user, offset, """
                SELECT i.id, left(i.content, 160) AS preview, i.created_at, count(*) OVER () AS total
                FROM idea i JOIN sys_user u ON i.owner_id = u.id
                WHERE u.username = ? AND u.enabled AND i.status = 'INBOX' AND i.project_id IS NULL
                ORDER BY i.created_at DESC, i.id DESC
                """, (rs, i) -> new Idea(rs.getString("id"), rs.getString("preview"),
                rs.getObject("created_at", OffsetDateTime.class)));
    }

    @GetMapping("/stock")
    Page<Stock> stock(Principal user, @RequestParam(defaultValue = "0") int offset) {
        return page(user, offset, """
                SELECT c.id, c.name, c.model, c.quantity, c.minimum_quantity, count(*) OVER () AS total
                FROM component c JOIN sys_user u ON c.owner_id = u.id
                WHERE u.username = ? AND u.enabled AND c.quantity < c.minimum_quantity
                ORDER BY c.quantity, c.id DESC
                """, (rs, i) -> new Stock(rs.getString("id"), rs.getString("name"), rs.getString("model"),
                rs.getInt("quantity"), rs.getInt("minimum_quantity")));
    }

    private <T> Page<T> page(Principal user, int offset, String sql, RowMapper<T> mapper) {
        if (offset < 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        List<Entry<T>> rows = jdbc.query(sql + " LIMIT 3 OFFSET ?",
                (rs, i) -> new Entry<>(rs.getLong("total"), mapper.mapRow(rs, i)), user.getName(), offset);
        return new Page<>(rows.isEmpty() ? 0 : rows.getFirst().total(), rows.stream().map(Entry::item).toList());
    }

    private record Entry<T>(long total, T item) {}
    record Page<T>(long total, List<T> items) {}
    record Task(String id, String title, String projectName, String status) {}
    record Project(String id, String name, long tasks, long done) {}
    record Idea(String id, String preview, OffsetDateTime createdAt) {}
    record Stock(String id, String name, String model, int quantity, int minimumQuantity) {}
}
