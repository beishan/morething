package com.morething.manual;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.util.List;

@RestController
@RequestMapping("/api/v1/products")
class ManualController {
    private static final RowMapper<Product> PRODUCT_ROW = (row, index) -> new Product(
            row.getString("id"), row.getString("name"), row.getString("brand"),
            row.getString("model"), row.getString("category"));
    private static final RowMapper<Manual> MANUAL_ROW = (row, index) -> new Manual(
            row.getString("id"), row.getString("title"), row.getString("content"));

    private final JdbcTemplate jdbc;

    ManualController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping
    List<Product> products(Principal principal, @RequestParam(defaultValue = "") String keyword,
                           @RequestParam(required = false) String category,
                           @RequestParam(defaultValue = "9223372036854775807") long before) {
        String query = text(keyword, 160, false);
        long owner = owner(principal);
        return jdbc.query("""
                SELECT p.id, p.name, p.brand, p.model, p.category FROM product p
                WHERE p.owner_id = ? AND p.id < ? AND (CAST(? AS text) IS NULL OR p.category = ?)
                    AND (strpos(lower(concat_ws(' ', p.name, p.brand, p.model, p.category)), lower(?)) > 0
                        OR EXISTS (
                            SELECT 1 FROM manual m WHERE m.owner_id = p.owner_id AND m.product_id = p.id
                                AND strpos(lower(concat_ws(' ', m.title, m.content)), lower(?)) > 0
                        ))
                ORDER BY p.id DESC LIMIT 21
                """, PRODUCT_ROW, owner, before, category, category, query, query);
    }

    @GetMapping("/categories")
    List<String> categories(Principal principal) {
        return jdbc.queryForList("""
                SELECT DISTINCT category FROM product WHERE owner_id = ? ORDER BY category
                """, String.class, owner(principal));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Product createProduct(Principal principal, @RequestBody ProductInput input) {
        ProductInput value = check(input);
        return jdbc.queryForObject("""
                INSERT INTO product (owner_id, name, brand, model, category) VALUES (?, ?, ?, ?, ?)
                RETURNING id, name, brand, model, category
                """, PRODUCT_ROW, owner(principal), value.name(), value.brand(), value.model(), value.category());
    }

    @PutMapping("/{productId}")
    Product updateProduct(Principal principal, @PathVariable long productId, @RequestBody ProductInput input) {
        ProductInput value = check(input);
        return jdbc.query("""
                UPDATE product SET name = ?, brand = ?, model = ?, category = ?
                WHERE id = ? AND owner_id = ? RETURNING id, name, brand, model, category
                """, PRODUCT_ROW, value.name(), value.brand(), value.model(), value.category(),
                productId, owner(principal)).stream().findFirst().orElseThrow(ManualController::missing);
    }

    @GetMapping("/{productId}/manuals")
    List<Manual> manuals(Principal principal, @PathVariable long productId) {
        long ownerId = productOwner(principal, productId);
        return jdbc.query("""
                SELECT id, title, content FROM manual WHERE owner_id = ? AND product_id = ? ORDER BY id
                """, MANUAL_ROW, ownerId, productId);
    }

    @PostMapping("/{productId}/manuals")
    @ResponseStatus(HttpStatus.CREATED)
    Manual createManual(Principal principal, @PathVariable long productId, @RequestBody ManualInput input) {
        long ownerId = productOwner(principal, productId);
        return jdbc.queryForObject("""
                INSERT INTO manual (owner_id, product_id, title, content) VALUES (?, ?, ?, ?)
                RETURNING id, title, content
                """, MANUAL_ROW, ownerId, productId, text(input.title(), 160, true), text(input.content(), 50_000, false));
    }

    @PutMapping("/{productId}/manuals/{manualId}")
    Manual updateManual(Principal principal, @PathVariable long productId, @PathVariable long manualId,
                        @RequestBody ManualInput input) {
        long ownerId = productOwner(principal, productId);
        return jdbc.query("""
                UPDATE manual SET title = ?, content = ?, updated_at = now()
                WHERE owner_id = ? AND product_id = ? AND id = ? RETURNING id, title, content
                """, MANUAL_ROW, text(input.title(), 160, true), text(input.content(), 50_000, false),
                ownerId, productId, manualId).stream().findFirst().orElseThrow(ManualController::missing);
    }

    private long owner(Principal principal) {
        return jdbc.query("SELECT id FROM sys_user WHERE username = ? AND enabled",
                (row, index) -> row.getLong("id"), principal.getName()).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    }

    private long productOwner(Principal principal, long productId) {
        return jdbc.query("""
                SELECT p.owner_id FROM product p JOIN sys_user u ON u.id = p.owner_id
                WHERE p.id = ? AND u.username = ? AND u.enabled
                """, (row, index) -> row.getLong("owner_id"), productId, principal.getName()).stream().findFirst()
                .orElseThrow(ManualController::missing);
    }

    private static ProductInput check(ProductInput input) {
        return new ProductInput(text(input.name(), 160, true), text(input.brand(), 120, false),
                text(input.model(), 120, false), text(input.category(), 80, false));
    }

    private static String text(String input, int limit, boolean required) {
        String result = input == null ? "" : input.strip();
        if ((required && result.isEmpty()) || result.length() > limit || result.indexOf(0) >= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return result;
    }

    private static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    record Product(String id, String name, String brand, String model, String category) {}
    record ProductInput(String name, String brand, String model, String category) {}
    record Manual(String id, String title, String content) {}
    record ManualInput(String title, String content) {}
}
