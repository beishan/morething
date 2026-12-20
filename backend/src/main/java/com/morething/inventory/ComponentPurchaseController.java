package com.morething.inventory;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.net.URI;
import java.security.Principal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static com.morething.inventory.InventoryController.*;

@RestController
@RequestMapping("/api/v1/components/{componentId}/purchases")
class ComponentPurchaseController {
    private static final RowMapper<Purchase> PURCHASE_ROW = (row, index) -> new Purchase(row.getString("id"),
            row.getObject("purchased_on", LocalDate.class), row.getString("vendor"), row.getString("purchase_url"),
            row.getInt("ordered_quantity"), row.getInt("received_quantity"));
    private final JdbcTemplate jdbc;
    private final StockLedger ledger;

    ComponentPurchaseController(JdbcTemplate jdbc, StockLedger ledger) {
        this.jdbc = jdbc;
        this.ledger = ledger;
    }

    @GetMapping
    List<Purchase> list(Principal principal, @PathVariable long componentId,
                        @RequestParam(defaultValue = "9223372036854775807") long before) {
        long ownerId = componentOwner(principal, componentId);
        return jdbc.query("""
                SELECT id, purchased_on, vendor, purchase_url, ordered_quantity, received_quantity
                FROM component_purchase WHERE owner_id = ? AND component_id = ? AND id < ?
                ORDER BY id DESC LIMIT 21
                """, PURCHASE_ROW, ownerId, componentId, before);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Purchase create(Principal principal, @PathVariable long componentId, @RequestBody Order input) {
        long ownerId = componentOwner(principal, componentId);
        if (input.purchasedOn() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        String vendor = text(input.vendor(), 160, false);
        String url = validUrl(text(input.purchaseUrl(), 2048, false));
        return jdbc.queryForObject("""
                INSERT INTO component_purchase (owner_id, component_id, purchased_on, vendor, purchase_url, ordered_quantity)
                VALUES (?, ?, ?, ?, ?, ?) RETURNING id, purchased_on, vendor, purchase_url, ordered_quantity, received_quantity
                """, PURCHASE_ROW, ownerId, componentId, input.purchasedOn(), vendor, url, positiveQuantity(input.orderedQuantity()));
    }

    @PostMapping("/{purchaseId}/receipts")
    @Transactional
    public ReceiptResult receive(Principal principal, @PathVariable long componentId, @PathVariable long purchaseId,
                                 @RequestBody Receipt input) {
        long ownerId = componentOwner(principal, componentId);
        int quantity = positiveQuantity(input.quantity());
        if (input.requestKey() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        Purchase order = jdbc.query("""
                SELECT id, purchased_on, vendor, purchase_url, ordered_quantity, received_quantity
                FROM component_purchase WHERE owner_id = ? AND component_id = ? AND id = ? FOR UPDATE
                """, PURCHASE_ROW, ownerId, componentId, purchaseId).stream().findFirst()
                .orElseThrow(InventoryController::missing);

        var prior = jdbc.query("""
                SELECT m.quantity, m.location FROM component_purchase_receipt r JOIN stock_movement m ON m.id = r.movement_id
                WHERE r.owner_id = ? AND r.component_id = ? AND r.purchase_id = ? AND r.request_key = ?
                """, (row, index) -> new Location(row.getString("location"), row.getInt("quantity")), ownerId, componentId, purchaseId, input.requestKey());
        if (!prior.isEmpty()) {
            if (prior.getFirst().quantity() != quantity
                    || (input.location() != null && !input.location().equals(prior.getFirst().name()))) throw new ResponseStatusException(HttpStatus.CONFLICT);
            return new ReceiptResult(order, ledger.balance(ownerId, componentId, false));
        }
        if (quantity > order.orderedQuantity() - order.receivedQuantity()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Received quantity exceeds remaining order");
        }

        MovementResult posted = ledger.post(ownerId, componentId, UUID.randomUUID(), Kind.RECEIPT,
                quantity, "采购到货 #" + purchaseId, null, input.location(), null);
        jdbc.update("""
                INSERT INTO component_purchase_receipt (owner_id, component_id, purchase_id, request_key, movement_id)
                VALUES (?, ?, ?, ?, ?)
                """, ownerId, componentId, purchaseId, input.requestKey(), Long.valueOf(posted.movement().id()));
        Purchase updated = jdbc.queryForObject("""
                UPDATE component_purchase SET received_quantity = received_quantity + ?
                WHERE owner_id = ? AND component_id = ? AND id = ?
                RETURNING id, purchased_on, vendor, purchase_url, ordered_quantity, received_quantity
                """, PURCHASE_ROW, quantity, ownerId, componentId, purchaseId);
        return new ReceiptResult(updated, posted.quantity());
    }

    private long componentOwner(Principal principal, long componentId) {
        return jdbc.query("""
                SELECT c.owner_id FROM component c JOIN sys_user u ON u.id = c.owner_id
                WHERE c.id = ? AND u.username = ? AND u.enabled
                """, (row, index) -> row.getLong("owner_id"), componentId, principal.getName())
                .stream().findFirst().orElseThrow(InventoryController::missing);
    }

    static String validUrl(String url) {
        if (url.isEmpty()) return url;
        try {
            URI uri = URI.create(url);
            if (uri.getHost() != null && ("http".equalsIgnoreCase(uri.getScheme())
                    || "https".equalsIgnoreCase(uri.getScheme())) && uri.getRawUserInfo() == null) {
                return url;
            }
        } catch (IllegalArgumentException ignored) {
            // Report malformed and unsupported links identically.
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid purchase URL");
    }

    record Order(LocalDate purchasedOn, String vendor, String purchaseUrl, BigDecimal orderedQuantity) {}
    record Receipt(UUID requestKey, BigDecimal quantity, String location) {}
    record Purchase(String id, LocalDate purchasedOn, String vendor, String purchaseUrl,
                    int orderedQuantity, int receivedQuantity) {}
    record ReceiptResult(Purchase purchase, int quantity) {}
}
