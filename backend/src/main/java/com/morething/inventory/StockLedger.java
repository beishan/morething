package com.morething.inventory;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

import static com.morething.inventory.InventoryController.*;

@Service
class StockLedger {
    static final RowMapper<Movement> MOVEMENT_ROW = (row, index) -> new Movement(
            row.getString("id"), Kind.valueOf(row.getString("kind")), row.getInt("quantity"),
            row.getInt("balance_after"), row.getObject("balance_before", Integer.class), row.getString("note"), row.getObject("created_at", OffsetDateTime.class));

    private final JdbcTemplate jdbc;

    StockLedger(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public MovementResult post(long ownerId, long componentId, UUID key, Kind kind, int quantity, String note, Integer expectedBalance) {
        int current = balance(ownerId, componentId, true);
        var prior = jdbc.query("""
                SELECT id, kind, quantity, balance_after, balance_before, note, created_at FROM stock_movement
                WHERE owner_id = ? AND component_id = ? AND request_key = ?
                """, MOVEMENT_ROW, ownerId, componentId, key);
        if (!prior.isEmpty()) {
            Movement entry = prior.getFirst();
            if (entry.kind() != kind || entry.quantity() != quantity || !entry.note().equals(note)
                    || (kind == Kind.COUNT && !Objects.equals(entry.balanceBefore(), expectedBalance))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Request key already used");
            }
            return new MovementResult(entry, current);
        }
        if (kind == Kind.COUNT && !Integer.valueOf(current).equals(expectedBalance)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Stock changed before count");
        }
        long next = kind == Kind.COUNT ? quantity : current + (long) kind.direction * quantity;
        if (next < 0 || next > Integer.MAX_VALUE) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Movement exceeds stock bounds");
        }
        jdbc.update("UPDATE component SET quantity = ? WHERE owner_id = ? AND id = ?", (int) next, ownerId, componentId);
        Movement movement = jdbc.queryForObject("""
                INSERT INTO stock_movement (owner_id, component_id, request_key, kind, quantity, balance_after, balance_before, note)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?) RETURNING id, kind, quantity, balance_after, balance_before, note, created_at
                """, MOVEMENT_ROW, ownerId, componentId, key, kind.name(), quantity, (int) next, current, note);
        return new MovementResult(movement, (int) next);
    }

    int balance(long ownerId, long componentId, boolean lock) {
        return jdbc.query("SELECT quantity FROM component WHERE owner_id = ? AND id = ?" + (lock ? " FOR UPDATE" : ""),
                (row, index) -> row.getInt("quantity"), ownerId, componentId)
                .stream().findFirst().orElseThrow(InventoryController::missing);
    }

}
