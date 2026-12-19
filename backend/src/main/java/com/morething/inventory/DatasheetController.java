package com.morething.inventory;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.morething.file.AttachmentStorage;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.security.Principal;
import java.util.List;
import java.util.UUID;

import static com.morething.inventory.InventoryController.*;

@RestController
@RequestMapping("/api/v1/datasheets")
class DatasheetController {
    private final JdbcTemplate jdbc;
    private final AttachmentStorage storage;
    private final TransactionTemplate transaction;
    private final ObjectMapper mapper;
    private final DatasheetArchive archive;

    DatasheetController(JdbcTemplate jdbc, AttachmentStorage storage, TransactionTemplate transaction, ObjectMapper mapper, DatasheetArchive archive) {
        this.archive = archive;
        this.jdbc = jdbc;
        this.storage = storage;
        this.transaction = transaction;
        this.mapper = mapper;
    }

    private long owner(Principal principal) {
        return jdbc.query("SELECT id FROM sys_user WHERE username = ? AND enabled",
                (row, index) -> row.getLong(1), principal.getName()).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    }

    @GetMapping("/matches")
    ComponentCatalog.Page<DatasheetArchive.Match> matches(Principal principal, @RequestParam String model,
            @RequestParam(defaultValue = "9223372036854775807") long before) {
        return archive.matches(owner(principal), text(model, 160, true), before);
    }

    @GetMapping("/{id}/baseline")
    DatasheetArchive.State baseline(Principal principal, @PathVariable long id) {
        return archive.state(owner(principal), id);
    }

    @GetMapping("/{id}/history")
    List<DatasheetArchive.Version> history(Principal principal, @PathVariable long id,
            @RequestParam(defaultValue = "9223372036854775807") long before) {
        return archive.history(owner(principal), id, before);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Result confirm(Principal principal, @RequestPart("draft") Draft draft,
                   @RequestPart("file") MultipartFile file) throws IOException {
        if (!draft.confirmed() || draft.requestKey() == null) throw invalid();
        Sheet sheet = validate(draft.sheet());
        String name = text(draft.name(), 160, draft.componentId() == null);
        String title = text(draft.title(), 160, true);
        long owner = owner(principal);
        if (draft.merge() != null && draft.componentId() == null) throw invalid();
        String json = mapper.writeValueAsString(sheet);
        try {
            // Keep commit inside the storage callback so rollback also removes the file.
            return storage.storeSource(file, stored -> {
                return transaction.execute(status -> {
                    if (draft.componentId() == null && !sheet.model().isEmpty()) {
                        archive.checkNew(owner, sheet.model(), draft.allowDuplicate());
                    }
                    long component = component(owner, draft, name, sheet);
                    var base = draft.merge() == null ? null : archive.state(owner, component);
                    long resource = jdbc.queryForObject("""
                            INSERT INTO technical_resource (owner_id, title, kind, model, content, datasheet, import_key, reference_only)
                            VALUES (?, ?, 'DATASHEET', ?, ?, ?::jsonb, ?, ?) RETURNING id
                            """, Long.class, owner, title, sheet.model(), summary(sheet), json, draft.requestKey(),
                            draft.componentId() != null && base == null);
                    jdbc.update("INSERT INTO component_resource (owner_id, component_id, resource_id) VALUES (?, ?, ?)",
                            owner, component, resource);
                    jdbc.update("""
                            INSERT INTO technical_resource_file (owner_id, resource_id, storage_key, name, media_type, size_bytes)
                            VALUES (?, ?, ?, ?, ?, ?)
                            """, owner, resource, stored.key(), stored.name(), stored.mediaType(), stored.sizeBytes());
                    if (draft.componentId() == null || base != null) {
                        archive.record(owner, component, resource, sheet, base, draft.merge());
                    }
                    return new Result(Long.toString(component), Long.toString(resource));
                });
            });
        } catch (DuplicateKeyException duplicate) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
    }

    private long component(long owner, Draft draft, String name, Sheet sheet) {
        Long id = draft.componentId();
        if (id != null) {
            return jdbc.query("SELECT id FROM component WHERE owner_id = ? AND id = ? FOR UPDATE",
                    (row, index) -> row.getLong(1), owner, id).stream().findFirst()
                    .orElseThrow(InventoryController::missing);
        }
        List<Parameter> parameters = sheet.parameters().stream()
                .map(p -> new Parameter(p.name(), p.value(), p.unit())).toList();
        return jdbc.queryForObject("""
                INSERT INTO component (owner_id, name, model, package_type, parameters, manufacturer, category, specification)
                VALUES (?, ?, ?, ?, ?::jsonb, ?, ?, ?) RETURNING id
                """, Long.class, owner, name, sheet.model(), sheet.packageType(), encode(parameters),
                text(draft.manufacturer(), 160, false), text(draft.category(), 80, false), text(draft.specification(), 4000, false));
    }

    static Sheet validate(Sheet sheet) {
        if (sheet == null || sheet.parameters() == null || sheet.pins() == null
                || sheet.parameters().size() > 40 || sheet.pins().size() > 256) throw invalid();
        return new Sheet(text(sheet.model(), 160, false), page(sheet.modelPage()),
                text(sheet.packageType(), 80, false), page(sheet.packagePage()),
                sheet.parameters().stream().map(p -> {
                    if (p == null) throw invalid();
                    String min = text(p.min(), 64, false);
                    String nom = text(p.nom(), 64, false);
                    String typ = text(p.typ(), 64, false);
                    String max = text(p.max(), 64, false);
                    String limits = ((min.isEmpty() ? "" : "Min " + min + " · ")
                            + (nom.isEmpty() ? "" : "Nom " + nom + " · ")
                            + (typ.isEmpty() ? "" : "Typ " + typ + " · ")
                            + (max.isEmpty() ? "" : "Max " + max + " · ")).replaceFirst(" · $", "");
                    String value = text(limits.isEmpty() ? p.value() : limits, 240, true);
                    return new Spec(text(p.name(), 80, true), value, text(p.unit(), 32, false),
                            page(p.page()), min, nom, typ, max, text(p.conditions(), 500, false), text(p.variant(), 160, false), null);
                }).toList(),
                sheet.pins().stream().map(p -> {
                    if (p == null) throw invalid();
                    return new Pin(text(p.number(), 32, true), text(p.name(), 80, true),
                            text(p.description(), 240, false), page(p.page()), text(p.packageType(), 80, false), null);
                }).toList());
    }

    private static Integer page(Integer value) {
        if (value != null && (value < 1 || value > 100000)) throw invalid();
        return value;
    }

    private static String ref(Integer page) {
        return page == null ? "" : " (p." + page + ")";
    }

    private static String summary(Sheet sheet) {
        StringBuilder content = new StringBuilder("型号 " + sheet.model() + ref(sheet.modelPage())
                + "\n封装 " + sheet.packageType() + ref(sheet.packagePage()));
        sheet.parameters().forEach(p -> content.append("\n").append(p.variant().isEmpty() ? "" : "[" + p.variant() + "] ")
                .append(p.name()).append(" ")
                .append(p.value()).append(" ").append(p.unit())
                .append(p.conditions().isEmpty() ? "" : " · " + p.conditions()).append(ref(p.page())));
        sheet.pins().forEach(p -> content.append("\n").append(p.packageType().isEmpty() ? "" : "[" + p.packageType() + "] ")
                .append("Pin ").append(p.number()).append(" ")
                .append(p.name()).append(" ").append(p.description()).append(ref(p.page())));
        return text(content.toString(), 30000, true);
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST);
    }

    record Draft(boolean confirmed, UUID requestKey, Long componentId, String name, String title, Sheet sheet,
                 boolean allowDuplicate, DatasheetArchive.Selection merge,
                 String manufacturer, String category, String specification) {}
    record Sheet(String model, Integer modelPage, String packageType, Integer packagePage,
                 List<Spec> parameters, List<Pin> pins) {}
    record Spec(String name, String value, String unit, Integer page,
                @JsonInclude(JsonInclude.Include.NON_EMPTY) String min,
                @JsonInclude(JsonInclude.Include.NON_EMPTY) String nom,
                @JsonInclude(JsonInclude.Include.NON_EMPTY) String typ,
                @JsonInclude(JsonInclude.Include.NON_EMPTY) String max,
                @JsonInclude(JsonInclude.Include.NON_EMPTY) String conditions,
                @JsonInclude(JsonInclude.Include.NON_EMPTY) String variant,
                @JsonInclude(JsonInclude.Include.NON_NULL) String sourceId) {}
    record Pin(String number, String name, String description, Integer page,
               @JsonInclude(JsonInclude.Include.NON_EMPTY) String packageType,
               @JsonInclude(JsonInclude.Include.NON_NULL) String sourceId) {}
    record Result(String componentId, String resourceId) {}
}
