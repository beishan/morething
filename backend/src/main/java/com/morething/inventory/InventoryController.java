package com.morething.inventory;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.security.Principal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/components")
class InventoryController {
    static final RowMapper<Component> COMPONENT_ROW = (row, index) -> new Component(
            row.getString("id"), row.getString("name"), row.getString("model"),
            row.getString("category"), row.getString("specification"), row.getString("storage_location"),
            row.getString("manufacturer"), row.getString("package_type"), decode(row.getString("parameters")),
            row.getInt("quantity"), row.getObject("minimum_quantity", Integer.class),
            row.getString("unit"), locations(row.getString("locations"), row.getString("storage_location"), row.getInt("quantity")));
    static final String SELECT_ITEM = """
            SELECT c.*, (SELECT concat('/api/v1/resources/', f.resource_id, '/files/', f.id)
                FROM component_photo f
                WHERE f.component_id = c.id AND f.owner_id = c.owner_id
                ORDER BY (f.id = c.cover_id) DESC NULLS LAST, f.id LIMIT 1) AS cover
            FROM component c
            """;
    static final RowMapper<Item> ITEM_ROW = (r, i) -> new Item(COMPONENT_ROW.mapRow(r, i),
            read(r.getString("purchase_info"), Purchase.class), r.getString("cover"));
    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules()
            .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final ComponentWorkspace workspace;
    private final ComponentCatalog catalog;
    private final JdbcTemplate jdbc;
    private final StockLedger ledger;

    InventoryController(JdbcTemplate jdbc, StockLedger ledger, ComponentCatalog catalog, ComponentWorkspace workspace) {
        this.workspace = workspace;
        this.catalog = catalog;
        this.jdbc = jdbc;
        this.ledger = ledger;
    }

    @GetMapping("/{componentId}")
    Item detail(Principal principal, @PathVariable long componentId) {
        return jdbc.query(SELECT_ITEM + " WHERE owner_id = ? AND id = ?",
                ITEM_ROW, owner(principal), componentId).stream().findFirst()
                .orElseThrow(InventoryController::missing);
    }

    @GetMapping
    List<Item> list(Principal principal, @RequestParam(defaultValue = "") String keyword,
                         @RequestParam(defaultValue = "9223372036854775807") long before,
                         @RequestParam(defaultValue = "false") boolean lowStock,
                         @RequestParam(required = false) String category) {
        long id = owner(principal);
        return catalog.list(id, keyword, before, lowStock, workspace.filter(id, text(category, 80, false)));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public Item create(Principal principal, @RequestBody Profile input) {
        Profile p = check(input);
        long id = owner(principal);
        lockOwner(id);
        if (input.requestKey() != null) {
            var prior = jdbc.queryForList("SELECT id FROM component WHERE owner_id = ? AND creation_key = ?",
                    Long.class, id, input.requestKey());
            if (!prior.isEmpty()) return detail(principal, prior.getFirst());
        }
        long component = jdbc.queryForObject("""
                INSERT INTO component (owner_id, name, model, category, specification, storage_location, minimum_quantity,
                                       manufacturer, package_type, parameters, unit, purchase_info, creation_key)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?::jsonb, ?) RETURNING id
                """, Long.class, id, p.name(), p.model(), p.category(), p.specification(), p.storageLocation(),
                checkedMinimum(p.minimumQuantity()), p.manufacturer(), p.packageType(), encode(p.parameters()),
                p.unit(), p.purchase() == null ? null : encode(p.purchase()), input.requestKey());
        if (p.locations() != null) ledger.allocate(id, component, p.locations(), true, null);
        return detail(principal, component);
    }

    private void lockOwner(long id) {
        jdbc.queryForObject("SELECT id FROM sys_user WHERE id = ? FOR UPDATE", Long.class, id);
    }

    @PutMapping("/{componentId}")
    @Transactional
    public Item edit(Principal principal, @PathVariable long componentId, @RequestBody Profile input) {
        Profile p = check(input);
        long id = owner(principal);
        lockOwner(id);
        ledger.balance(id, componentId, true);
        Component current = detail(principal, componentId).component();
        if (p.locations() != null && !current.locations().equals(input.expectedLocations())
                && !current.locations().equals(p.locations())) throw new ResponseStatusException(HttpStatus.CONFLICT);
        if (input.unit() != null && !p.unit().equals(current.unit()) && Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT FROM stock_movement WHERE owner_id = ? AND component_id = ?)",
                Boolean.class, id, componentId))) throw new ResponseStatusException(HttpStatus.CONFLICT);
        jdbc.update("""
                UPDATE component SET name = ?, model = ?, category = ?, specification = ?, minimum_quantity = ?,
                    manufacturer = coalesce(?, manufacturer), package_type = coalesce(?, package_type),
                    parameters = coalesce(?::jsonb, parameters), unit = coalesce(?, unit),
                    purchase_info = coalesce(?::jsonb, purchase_info)
                WHERE owner_id = ? AND id = ?
                """, p.name(), p.model(), p.category(), p.specification(), checkedMinimum(p.minimumQuantity()),
                input.manufacturer() == null ? null : p.manufacturer(), input.packageType() == null ? null : p.packageType(),
                input.parameters() == null ? null : encode(p.parameters()), input.unit() == null ? null : p.unit(),
                p.purchase() == null ? null : encode(p.purchase()), id, componentId);
        if (p.locations() != null && !current.locations().equals(p.locations())) {
            ledger.allocate(id, componentId, p.locations(), false, current.locations());
        } else if (p.locations() == null && current.locations().size() == 1 && !p.storageLocation().equals(current.storageLocation())) {
            ledger.allocate(id, componentId, List.of(new Location(p.storageLocation(), current.quantity())), false, current.locations());
        }
        return detail(principal, componentId);
    }

    record Photo(String id, String name, String url) {}
    record PhotoChanges(List<Long> removed, Long coverId) {}

    @GetMapping("/{componentId}/photos")
    List<Photo> photos(Principal principal, @PathVariable long componentId,
                       @RequestParam(defaultValue = "0") long after) {
        long ownerId = owner(principal);
        if (jdbc.queryForList("SELECT id FROM component WHERE owner_id = ? AND id = ?",
                Long.class, ownerId, componentId).isEmpty()) throw missing();
        return jdbc.query("""
                SELECT id, name, resource_id FROM component_photo
                WHERE owner_id = ? AND component_id = ? AND id > ? ORDER BY id LIMIT 100
                """, (r, i) -> new Photo(r.getString("id"), r.getString("name"),
                "/api/v1/resources/" + r.getString("resource_id") + "/files/" + r.getString("id")),
                ownerId, componentId, after);
    }

    @PutMapping("/{componentId}/photos")
    @Transactional
    public Item updatePhotos(Principal principal, @PathVariable long componentId, @RequestBody PhotoChanges changes) {
        long ownerId = owner(principal);
        if (changes.removed() == null || changes.removed().size() > 1000 || changes.removed().contains(null))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        if (jdbc.queryForList("SELECT id FROM component WHERE owner_id = ? AND id = ? FOR UPDATE",
                Long.class, ownerId, componentId).isEmpty()) throw missing();
        var ids = new HashSet<>(changes.removed());
        if (!ids.isEmpty()) {
            // Validate the original link even on retries after a lost response.
            int applied = new NamedParameterJdbcTemplate(jdbc).update("""
                    INSERT INTO component_photo_removal (owner_id, component_id, resource_id, file_id)
                    SELECT cr.owner_id, cr.component_id, cr.resource_id, f.id
                    FROM component_resource cr JOIN technical_resource_file f
                      ON f.owner_id = cr.owner_id AND f.resource_id = cr.resource_id
                    WHERE cr.owner_id = :owner AND cr.component_id = :component
                      AND f.id IN (:ids) AND f.media_type LIKE 'image/%'
                    ON CONFLICT (owner_id, component_id, file_id) DO UPDATE SET resource_id = excluded.resource_id
                    """, Map.of("owner", ownerId, "component", componentId, "ids", ids));
            if (applied != ids.size()) throw missing();
        }
        if (changes.coverId() != null) return cover(principal, componentId, changes.coverId());
        jdbc.update("""
                UPDATE component SET cover_id = NULL WHERE owner_id = ? AND id = ? AND EXISTS (
                    SELECT FROM component_photo_removal r WHERE r.owner_id = component.owner_id
                    AND r.component_id = component.id AND r.file_id = component.cover_id)
                """, ownerId, componentId);
        return detail(principal, componentId);
    }

    @PutMapping("/{componentId}/cover/{fileId}")
    Item cover(Principal principal, @PathVariable long componentId, @PathVariable long fileId) {
        if (jdbc.update("""
                UPDATE component c SET cover_id = ? WHERE owner_id = ? AND id = ? AND EXISTS (
                    SELECT FROM component_photo f
                    WHERE f.owner_id = c.owner_id AND f.component_id = c.id AND f.id = ?)
                """, fileId, owner(principal), componentId, fileId) == 0) throw missing();
        return detail(principal, componentId);
    }

    @GetMapping("/{componentId}/movements")
    List<Movement> movements(Principal principal, @PathVariable long componentId,
                             @RequestParam(defaultValue = "9223372036854775807") long before) {
        long ownerId = owner(principal);
        ledger.balance(ownerId, componentId, false);
        return jdbc.query("""
                SELECT id, kind, quantity, balance_after, balance_before, note, created_at, location, local_quantity, location_before, location_after FROM stock_movement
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
                input.expectedBalance(), input.location(), input.expectedLocal());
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
                }).toList(), input.unit() == null ? "个" : text(input.unit(), 16, true),
                checkedLocations(input.locations()), null, checkedPurchase(input.purchase()), input.requestKey());
    }

    private static Purchase checkedPurchase(Purchase p) {
        if (p == null) return null;
        if ((p.price() != null && p.price().signum() < 0) || (p.shipping() != null && p.shipping().signum() < 0))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return new Purchase(text(p.shop(), 160, false), p.price(), p.date(),
                ComponentPurchaseController.validUrl(text(p.url(), 2048, false)), p.shipping());
    }

    private static List<Location> checkedLocations(List<Location> values) {
        if (values == null) return null;
        if (values.isEmpty() || values.size() > 32) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var names = new HashSet<String>();
        long sum = 0;
        for (Location loc : values) {
            if (loc == null || loc.quantity() < 0 || loc.name() == null || !loc.name().equals(text(loc.name(), 160, false))
                    || !names.add(loc.name()) || (sum += loc.quantity()) > Integer.MAX_VALUE)
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return values;
    }

    static List<Location> locations(String json, String name, int quantity) {
        return json == null ? List.of(new Location(name, quantity)) : List.of(read(json, Location[].class));
    }

    private static <T> T read(String value, Class<T> type) {
        if (value == null) return null;
        try {
            return JSON.readValue(value, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    static String encode(Object parameters) {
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
                   String manufacturer, String packageType, List<Parameter> parameters, String unit, List<Location> locations,
                   List<Location> expectedLocations, Purchase purchase, UUID requestKey) {}
    record Purchase(String shop, BigDecimal price, LocalDate date, String url, BigDecimal shipping) {}
    record Location(String name, int quantity) {
        @com.fasterxml.jackson.annotation.JsonCreator
        static Location of(@com.fasterxml.jackson.annotation.JsonProperty("name") String name,
                           @com.fasterxml.jackson.annotation.JsonProperty("quantity") BigDecimal quantity) {
            return new Location(name, nonnegativeQuantity(quantity));
        }
    }
    record Item(@com.fasterxml.jackson.annotation.JsonUnwrapped Component component, Purchase purchase, String cover) {}
    record Component(String id, String name, String model, String category, String specification, String storageLocation,
                     String manufacturer, String packageType, List<Parameter> parameters, int quantity, Integer minimumQuantity,
                     String unit, List<Location> locations) {}
    record Entry(UUID requestKey, Kind kind, BigDecimal quantity, String note, Integer expectedBalance, String location, Integer expectedLocal) {}
    record Movement(String id, Kind kind, int quantity, int balanceAfter, Integer balanceBefore, String note, OffsetDateTime createdAt,
                    String location, Integer localQuantity, Integer locationBefore, Integer locationAfter) {}
    record MovementResult(Movement movement, int quantity) {}
}
