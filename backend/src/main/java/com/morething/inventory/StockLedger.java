package com.morething.inventory;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.ArrayList;
import java.util.Objects;
import java.util.UUID;

import static com.morething.inventory.InventoryController.*;

@Service
class StockLedger {
    static final RowMapper<Movement> MOVEMENT_ROW = (row, index) -> new Movement(
            row.getString("id"), Kind.valueOf(row.getString("kind")), row.getInt("quantity"),
            row.getInt("balance_after"), row.getObject("balance_before", Integer.class), row.getString("note"), row.getObject("created_at", OffsetDateTime.class),
            row.getString("location"), row.getObject("local_quantity", Integer.class),
            row.getObject("location_before", Integer.class), row.getObject("location_after", Integer.class));

    private final JdbcTemplate jdbc;

    StockLedger(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public MovementResult post(long ownerId, long componentId, UUID key, Kind kind, int quantity, String note,
                               Integer expectedBalance, String location, Integer expectedLocal) {
        int current = balance(ownerId, componentId, true);
        var prior = jdbc.query("""
                SELECT id, kind, quantity, balance_after, balance_before, note, created_at, location, local_quantity, location_before, location_after FROM stock_movement
                WHERE owner_id = ? AND component_id = ? AND request_key = ?
                """, MOVEMENT_ROW, ownerId, componentId, key);
        if (!prior.isEmpty()) {
            Movement entry = prior.getFirst();
            if (entry.kind() != kind || !Objects.equals(entry.localQuantity() == null ? entry.quantity() : entry.localQuantity(), quantity)
                    || (location != null && !location.equals(entry.location())) || !entry.note().equals(note)
                    || (kind == Kind.COUNT && (!Objects.equals(entry.balanceBefore(), expectedBalance)
                    || (location != null && !Objects.equals(entry.locationBefore(), expectedLocal))))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Request key already used");
            }
            return new MovementResult(entry, current);
        }
        if (kind == Kind.COUNT && !Integer.valueOf(current).equals(expectedBalance)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Stock changed before count");
        }
        var places = new ArrayList<>(jdbc.queryForObject(
                "SELECT locations, storage_location FROM component WHERE owner_id = ? AND id = ?",
                (r, i) -> locations(r.getString(1), r.getString(2), current), ownerId, componentId));
        if (location == null && places.size() > 1 && kind == Kind.COUNT)
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        Location loc = location == null ? places.getFirst() : places.stream().filter(l -> l.name().equals(location))
                .findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT));
        if (kind == Kind.COUNT && location != null && !Objects.equals(expectedLocal, loc.quantity()))
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        long local = kind == Kind.COUNT ? quantity : loc.quantity() + (long) kind.direction * quantity;
        long next = current + local - loc.quantity();
        if (local < 0 || next < 0 || next > Integer.MAX_VALUE) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Movement exceeds stock bounds");
        }
        places.set(places.indexOf(loc), new Location(loc.name(), (int) local));
        update(ownerId, componentId, places, (int) next);
        Movement movement = jdbc.queryForObject("""
                INSERT INTO stock_movement (owner_id, component_id, request_key, kind, quantity, balance_after,
                    balance_before, note, location, local_quantity, location_before, location_after)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING *
                """, MOVEMENT_ROW, ownerId, componentId, key, kind.name(), kind == Kind.COUNT ? (int) next : quantity,
                (int) next, current, note, loc.name(), quantity, loc.quantity(), (int) local);
        return new MovementResult(movement, (int) next);
    }

    private void update(long owner, long id, List<Location> places, int total) {
        jdbc.update("""
                UPDATE component SET quantity = ?, locations = ?::jsonb, storage_location = ?
                WHERE owner_id = ? AND id = ?
                """, total, encode(places), places.getFirst().name(), owner, id);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void allocate(long owner, long id, List<Location> places, boolean initial, List<Location> previous) {
        int before = balance(owner, id, true);
        int total = places.stream().mapToInt(Location::quantity).sum();
        update(owner, id, places, total);
        if (initial && total == 0) return;
        String note = initial ? "期初入库 " : "调整位置与数量 " + summary(previous) + " → ";
        jdbc.update("""
                INSERT INTO stock_movement (owner_id, component_id, request_key, kind, quantity, balance_after, balance_before, note)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, owner, id, UUID.randomUUID(), initial ? "RECEIPT" : "COUNT", total, total, before, note + summary(places));
    }

    private String summary(List<Location> places) {
        return places.stream().map(p -> (p.name().isEmpty() ? "未分配" : p.name()) + " × " + p.quantity())
                .collect(java.util.stream.Collectors.joining("、"));
    }

    int balance(long ownerId, long componentId, boolean lock) {
        return jdbc.query("SELECT quantity FROM component WHERE owner_id = ? AND id = ?" + (lock ? " FOR UPDATE" : ""),
                (row, index) -> row.getInt("quantity"), ownerId, componentId)
                .stream().findFirst().orElseThrow(InventoryController::missing);
    }

}
