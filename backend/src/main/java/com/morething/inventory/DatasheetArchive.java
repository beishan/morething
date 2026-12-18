package com.morething.inventory;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Function;

import static com.morething.inventory.DatasheetController.*;
import static com.morething.inventory.InventoryController.*;

@Service
class DatasheetArchive {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    DatasheetArchive(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    record Match(String id, String model, String name, String packageType, String manufacturer, int quantity) {}
    record State(Match component, Sheet sheet, UUID revision, Electrical.Rules rules) {}
    record Selection(UUID revision, List<Integer> parameters, List<Integer> pins) {}
    record Version(String resourceId, String title, OffsetDateTime createdAt, Sheet previous, Sheet current) {}

    static String modelKey(String model) {
        return model.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
    }

    ComponentCatalog.Page<Match> matches(long owner, String model, long before) {
        var rows = jdbc.query("""
                SELECT id, model, name, package_type, manufacturer, quantity FROM component
                WHERE owner_id = ? AND upper(regexp_replace(model, '[[:space:]]', '', 'g')) = ?
                    AND id < ? ORDER BY id DESC LIMIT 21
                """, (r, i) -> new Match(r.getString(1), r.getString(2), r.getString(3),
                r.getString(4), r.getString(5), r.getInt(6)), owner, modelKey(model), before);
        return ComponentCatalog.page(rows, Match::id);
    }

    void checkNew(long owner, String model, boolean allowDuplicate) {
        // Serialize concurrent PDF creates for this account, including explicit duplicates.
        jdbc.queryForObject("SELECT id FROM sys_user WHERE id = ? FOR UPDATE", Long.class, owner);
        if (!allowDuplicate && !matches(owner, model, Long.MAX_VALUE).items().isEmpty()) throw stale();
    }

    private String json(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private Sheet read(String json) {
        try {
            return json == null ? null : mapper.readValue(json, Sheet.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    List<Version> history(long owner, long id, long before) {
        return jdbc.query("""
                SELECT v.resource_id, r.title, v.created_at, v.previous_sheet, v.current_sheet
                FROM component_revision v JOIN technical_resource r ON r.owner_id = v.owner_id AND r.id = v.resource_id
                WHERE v.owner_id = ? AND v.component_id = ? AND v.resource_id < ?
                ORDER BY v.resource_id DESC LIMIT 5
                """, (r, i) -> new Version(r.getString(1), r.getString(2), r.getObject(3, OffsetDateTime.class),
                read(r.getString(4)), read(r.getString(5))), owner, id, before);
    }

    record Effective(Component component, long resource, Sheet sheet) {}

    // Fetch one current version per component, including pre-versioning imports, in a single query.
    private static final String EFFECTIVE = """
            SELECT c.*, v.resource_id AS revision_id, v.current_sheet, legacy.id AS legacy_id, legacy.datasheet
            FROM component c
            LEFT JOIN LATERAL (
                SELECT resource_id, current_sheet FROM component_revision
                WHERE owner_id = c.owner_id AND component_id = c.id ORDER BY resource_id DESC LIMIT 1
            ) v ON true
            LEFT JOIN LATERAL (
                SELECT r.id, r.datasheet FROM component_resource cr JOIN technical_resource r
                  ON cr.owner_id = r.owner_id AND cr.resource_id = r.id
                WHERE v.resource_id IS NULL AND cr.owner_id = c.owner_id AND cr.component_id = c.id
                  AND r.datasheet IS NOT NULL AND NOT r.reference_only
                  AND NOT EXISTS (SELECT 1 FROM component_revision a WHERE a.owner_id = r.owner_id AND a.resource_id = r.id)
                  AND upper(regexp_replace(r.datasheet->>'model', '[[:space:]]', '', 'g'))
                    = upper(regexp_replace(c.model, '[[:space:]]', '', 'g'))
                  AND upper(regexp_replace(r.datasheet->>'packageType', '[[:space:]]', '', 'g'))
                    = upper(regexp_replace(c.package_type, '[[:space:]]', '', 'g'))
                ORDER BY r.id DESC LIMIT 1
            ) legacy ON true
            WHERE c.owner_id = ?
            """;

    List<Effective> scan(long owner, long before, String pkg, int minStock, String keyword) {
        return jdbc.query(EFFECTIVE + """
                AND c.id < ? AND c.quantity >= ?
                AND (? = '' OR upper(regexp_replace(c.package_type, '[[:space:]]', '', 'g')) = ?)
                AND strpos(lower(concat_ws(' ', c.name, c.model, c.manufacturer, c.category)), lower(?)) > 0
                ORDER BY c.id DESC LIMIT 51
                """, this::effective, owner, before, minStock, pkg, pkg, keyword);
    }

    Effective lookup(long owner, long id) {
        return jdbc.query(EFFECTIVE + " AND c.id = ?", this::effective, owner, id).stream()
                .findFirst().orElseThrow(InventoryController::missing);
    }

    State state(long owner, long id) {
        var row = lookup(owner, id);
        var c = row.component();
        var component = new Match(c.id(), c.model(), c.name(), c.packageType(), c.manufacturer(), c.quantity());
        String fingerprint = "v9/" + owner + "/" + id + "/" + row.resource() + "/" + json(row.sheet());
        return new State(component, row.sheet(), UUID.nameUUIDFromBytes(fingerprint.getBytes(StandardCharsets.UTF_8)),
                Electrical.RULES);
    }

    private Effective effective(java.sql.ResultSet r, int index) throws java.sql.SQLException {
        var c = COMPONENT_ROW.mapRow(r, index);
        long resource = r.getLong("revision_id");
        Sheet prior;
        if (resource != 0) prior = read(r.getString("current_sheet"));
        else {
            resource = r.getLong("legacy_id");
            prior = resource == 0 ? null : sourced(read(r.getString("datasheet")), Long.toString(resource));
        }
        boolean compatible = prior != null && modelKey(prior.model()).equals(modelKey(c.model()))
                && modelKey(prior.packageType()).equals(modelKey(c.packageType()));
        // Manual profile edits win. Carry conditions and provenance only for unchanged summary rows.
        var pool = new ArrayList<>(compatible ? prior.parameters() : List.<Spec>of());
        List<Spec> parameters = new ArrayList<>();
        for (var p : c.parameters()) {
            var match = pool.stream().filter(s -> summary(s).equals(p)).findFirst();
            if (match.isPresent()) {
                parameters.add(match.get());
                pool.remove(match.get());
            } else parameters.add(new Spec(p.name(), p.value(), p.unit(), null, null, null, null, null, null, null, null));
        }
        return new Effective(c, resource, new Sheet(c.model(), null, c.packageType(), null, parameters,
                compatible ? prior.pins() : List.of()));
    }

    private static Sheet sourced(Sheet s, String id) {
        return new Sheet(s.model(), null, s.packageType(), null, s.parameters().stream().map(p ->
                new Spec(p.name(), p.value(), p.unit(), p.page(), p.min(), p.nom(), p.typ(), p.max(),
                        p.conditions(), p.variant(), id)).toList(), s.pins().stream().map(p ->
                new Pin(p.number(), p.name(), p.description(), p.page(), p.packageType(), id)).toList());
    }

    private static Parameter summary(Spec p) {
        return new Parameter(p.name(), p.value(), p.unit());
    }

    private static String field(String value) {
        return value == null ? "" : value.strip().replaceAll("\\s+", " ");
    }

    private static List<String> pinKey(Pin p, String fallback) {
        return List.of(modelKey(field(p.packageType()).isEmpty() ? fallback : p.packageType()), modelKey(p.number()));
    }

    private static <T> List<T> merge(List<T> old, List<T> incoming, List<Integer> picks,
                                     Function<T, List<String>> key, int limit) {
        if (picks == null || picks.size() > limit) throw bad();
        var result = new ArrayList<>(old);
        var used = new HashSet<List<String>>();
        for (Integer i : picks) {
            if (i == null || i < 0 || i >= incoming.size()) throw bad();
            T item = incoming.get(i);
            var identity = key.apply(item);
            if (!used.add(identity)) throw bad();
            int found = -1;
            for (int j = 0; j < old.size(); j++) {
                if (!identity.equals(key.apply(old.get(j)))) continue;
                if (found != -1) throw bad();
                found = j;
            }
            if (found == -1) result.add(item);
            else result.set(found, item);
        }
        if (result.size() > limit) throw bad();
        return result;
    }

    void record(long owner, long id, long resource, Sheet sheet, State base, Selection picks) {
        var incoming = sourced(sheet, Long.toString(resource));
        Sheet current = incoming;
        if (base != null) {
            var old = base.sheet();
            if (!base.revision().equals(picks.revision())) throw stale();
            if (!modelKey(old.model()).equals(modelKey(sheet.model()))
                    || !modelKey(old.packageType()).equals(modelKey(sheet.packageType()))) throw bad();
            var parameters = merge(old.parameters(), incoming.parameters(), picks.parameters(), Electrical::key, 40);
            var pins = merge(old.pins(), incoming.pins(), picks.pins(), p -> pinKey(p, old.packageType()), 256);
            if (picks.parameters().isEmpty() && picks.pins().isEmpty()) throw bad();
            current = new Sheet(old.model(), null, old.packageType(), null, parameters, pins);
            jdbc.update("UPDATE component SET parameters = ?::jsonb WHERE owner_id = ? AND id = ?",
                    encode(parameters.stream().map(DatasheetArchive::summary).toList()), owner, id);
        }
        jdbc.update("""
                INSERT INTO component_revision(owner_id, component_id, resource_id, previous_sheet, current_sheet)
                VALUES (?, ?, ?, ?::jsonb, ?::jsonb)
                """, owner, id, resource, base == null ? null : json(base.sheet()), json(current));
    }

    private static ResponseStatusException stale() {
        return new ResponseStatusException(HttpStatus.CONFLICT);
    }

    private static ResponseStatusException bad() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST);
    }
}
