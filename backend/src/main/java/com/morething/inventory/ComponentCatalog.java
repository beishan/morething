package com.morething.inventory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static com.morething.inventory.InventoryController.*;

@Repository
class ComponentCatalog {
    private final JdbcTemplate jdbc;

    private final ObjectMapper mapper;

    private final DatasheetArchive archive;

    ComponentCatalog(JdbcTemplate jdbc, ObjectMapper mapper, DatasheetArchive archive) {
        this.archive = archive;
        this.mapper = mapper;
        this.jdbc = jdbc;
    }

    List<Component> search(long owner, String keyword, long before, boolean lowStock) {
        return jdbc.query("""
                SELECT * FROM component WHERE owner_id = ? AND id < ?
                    AND (NOT ? OR quantity < minimum_quantity)
                    AND strpos(lower(concat_ws(' ', name, model, manufacturer, package_type, category,
                        specification, storage_location, (SELECT string_agg(concat_ws(' ',
                            p->>'name', p->>'value', p->>'unit'), ' ') FROM jsonb_array_elements(parameters) p))), lower(?)) > 0
                ORDER BY id DESC LIMIT 21
                """, COMPONENT_ROW, owner, before, lowStock, text(keyword, 160, false));
    }

    @Transactional(readOnly = true)
    public Detail detail(long owner, long id, long before) {
        Component component = jdbc.query("SELECT * FROM component WHERE owner_id = ? AND id = ?",
                COMPONENT_ROW, owner, id).stream().findFirst().orElseThrow(InventoryController::missing);
        List<Resource> resources = jdbc.query("""
                SELECT r.* FROM component_resource c JOIN technical_resource r
                    ON c.owner_id = r.owner_id AND c.resource_id = r.id
                WHERE c.owner_id = ? AND c.component_id = ? AND r.id < ?
                ORDER BY r.id DESC LIMIT 21
                """, (row, index) -> new Resource(row.getString("id"), row.getString("title"),
                row.getString("kind"), row.getString("model"), row.getString("content"), row.getString("source_url"),
                snapshot(row.getString("datasheet"))),
                owner, id, before);
        return new Detail(component, page(resources, Resource::id), archive.state(owner, id).sheet());
    }

    private JsonNode snapshot(String json) {
        if (json == null) return null;
        try {
            return mapper.readTree(json);
        } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
            throw new IllegalStateException(invalid);
        }
    }

    static <T> Page<T> page(List<T> rows, java.util.function.Function<T, String> id) {
        return rows.size() <= 20 ? new Page<>(rows, null) : new Page<>(rows.subList(0, 20), id.apply(rows.get(19)));
    }

    record Resource(String id, String title, String kind, String model, String content, String sourceUrl,
                    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) JsonNode datasheet) {}
    record Page<T>(List<T> items, String nextBefore) {}
    record Detail(Component component, Page<Resource> resources, DatasheetController.Sheet currentSheet) {}
}
