package com.morething.inventory;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.security.Principal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/components")
class InventoryController {
    static final RowMapper<Component> COMPONENT_ROW = (row, index) -> new Component(
            row.getString("id"), row.getString("name"), row.getString("model"),
            row.getString("category"), row.getString("specification"), row.getString("storage_location"),
            row.getString("manufacturer"), row.getString("package_type"), decode(row.getString("parameters")),
            row.getInt("quantity"), row.getObject("minimum_quantity", Integer.class));
    private static final ObjectMapper JSON = new ObjectMapper();
    private final ComponentCatalog catalog;
    private final JdbcTemplate jdbc;
    private final StockLedger ledger;

    InventoryController(JdbcTemplate jdbc, StockLedger ledger, ComponentCatalog catalog) {
        this.catalog = catalog;
        this.jdbc = jdbc;
        this.ledger = ledger;
    }

    @GetMapping("/{componentId}")
    Component detail(Principal principal, @PathVariable long componentId) {
        return jdbc.query("SELECT * FROM component WHERE owner_id = ? AND id = ?",
                COMPONENT_ROW, owner(principal), componentId).stream().findFirst()
                .orElseThrow(InventoryController::missing);
    }

    @GetMapping
    List<Component> list(Principal principal, @RequestParam(defaultValue = "") String keyword,
                         @RequestParam(defaultValue = "9223372036854775807") long before,
                         @RequestParam(defaultValue = "false") boolean lowStock) {
        return catalog.search(owner(principal), keyword, before, lowStock);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Component create(Principal principal, @RequestBody Profile input) {
        Profile profile = check(input);
        return jdbc.queryForObject("""
                INSERT INTO component (owner_id, name, model, category, specification, storage_location, minimum_quantity,
                                       manufacturer, package_type, parameters)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb) RETURNING *
                """, COMPONENT_ROW, owner(principal), profile.name(), profile.model(), profile.category(),
                profile.specification(), profile.storageLocation(), checkedMinimum(profile.minimumQuantity()),
                profile.manufacturer(), profile.packageType(), encode(profile.parameters()));
    }

    @PutMapping("/{componentId}")
    Component edit(Principal principal, @PathVariable long componentId, @RequestBody Profile input) {
        Profile profile = check(input);
        return jdbc.query("""
                UPDATE component SET name = ?, model = ?, category = ?, specification = ?, storage_location = ?, minimum_quantity = ?,
                    manufacturer = coalesce(?, manufacturer), package_type = coalesce(?, package_type),
                    parameters = coalesce(?::jsonb, parameters)
                WHERE owner_id = ? AND id = ? RETURNING *
                """, COMPONENT_ROW, profile.name(), profile.model(), profile.category(), profile.specification(),
                profile.storageLocation(), checkedMinimum(profile.minimumQuantity()),
                input.manufacturer() == null ? null : profile.manufacturer(), input.packageType() == null ? null : profile.packageType(),
                input.parameters() == null ? null : encode(profile.parameters()), owner(principal), componentId).stream().findFirst()
                .orElseThrow(InventoryController::missing);
    }

    @GetMapping("/{componentId}/movements")
    List<Movement> movements(Principal principal, @PathVariable long componentId,
                             @RequestParam(defaultValue = "9223372036854775807") long before) {
        long ownerId = owner(principal);
        ledger.balance(ownerId, componentId, false);
        return jdbc.query("""
                SELECT id, kind, quantity, balance_after, balance_before, note, created_at FROM stock_movement
                WHERE owner_id = ? AND component_id = ? AND id < ? ORDER BY id DESC LIMIT 21
                """, StockLedger.MOVEMENT_ROW, ownerId, componentId, before);
    }

    @PostMapping("/{componentId}/movements")
    @Transactional
    public MovementResult move(Principal principal, @PathVariable long componentId, @RequestBody Entry input) {
        if (input.kind() == null || input.requestKey() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        int quantity = input.kind() == Kind.COUNT ? nonnegativeQuantity(input.quantity()) : positiveQuantity(input.quantity());
        if (input.kind() == Kind.COUNT && (input.expectedBalance() == null || input.expectedBalance() < 0)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        String note = text(input.note(), 1000, false);
        return ledger.post(owner(principal), componentId, input.requestKey(), input.kind(), quantity, note,
                input.expectedBalance());
    }

    static int positiveQuantity(BigDecimal value) {
        int quantity = nonnegativeQuantity(value);
        if (quantity == 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return quantity;
    }

    private static Integer checkedMinimum(BigDecimal value) {
        return value == null ? null : nonnegativeQuantity(value);
    }

    private static int nonnegativeQuantity(BigDecimal value) {
        if (value != null) {
            try {
                int quantity = value.intValueExact();
                if (quantity >= 0) return quantity;
            } catch (ArithmeticException ignored) {
                // The stock ledger accepts positive whole units within the integer range.
            }
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    }

    private long owner(Principal principal) {
        return jdbc.query("SELECT id FROM sys_user WHERE username = ? AND enabled",
                (row, index) -> row.getLong("id"), principal.getName()).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    }

    private static Profile check(Profile input) {
        if (input.parameters() != null && input.parameters().size() > 40) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return new Profile(text(input.name(), 160, true), text(input.model(), 160, false),
                text(input.category(), 80, false), text(input.specification(), 4000, false),
                text(input.storageLocation(), 160, false), input.minimumQuantity(),
                text(input.manufacturer(), 160, false), text(input.packageType(), 80, false),
                input.parameters() == null ? List.of() : input.parameters().stream().map(p -> {
                    if (p == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
                    return new Parameter(text(p.name(), 80, true), text(p.value(), 240, true), text(p.unit(), 32, false));
                }).toList());
    }

    static String encode(List<Parameter> parameters) {
        try {
            return JSON.writeValueAsString(parameters);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<Parameter> decode(String json) {
        try {
            return List.of(JSON.readValue(json, Parameter[].class));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    static String text(String input, int max, boolean required) {
        String value = input == null ? "" : input.strip();
        if ((required && value.isEmpty()) || value.length() > max || value.indexOf(0) >= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return value;
    }

    static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    enum Kind {
        RECEIPT(1), USE(-1), RETURN(1), DISCARD(-1), COUNT(0);
        final int direction;
        Kind(int direction) { this.direction = direction; }
    }
    record Parameter(String name, String value, String unit) {}
    record Profile(String name, String model, String category, String specification, String storageLocation, BigDecimal minimumQuantity,
                   String manufacturer, String packageType, List<Parameter> parameters) {}
    record Component(String id, String name, String model, String category, String specification, String storageLocation,
                     String manufacturer, String packageType, List<Parameter> parameters, int quantity, Integer minimumQuantity) {}
    record Entry(UUID requestKey, Kind kind, BigDecimal quantity, String note, Integer expectedBalance) {}
    record Movement(String id, Kind kind, int quantity, int balanceAfter, Integer balanceBefore, String note, OffsetDateTime createdAt) {}
    record MovementResult(Movement movement, int quantity) {}
}
