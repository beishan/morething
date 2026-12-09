package com.morething.manual;

import com.morething.file.AttachmentStorage;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.security.Principal;
import java.util.HashSet;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.List;
import java.util.UUID;

import static com.morething.file.AttachmentStorage.Collection.MANUAL;

@RestController
@RequestMapping("/api/v1/products/{productId}/manuals/{manualId}/files")
class ManualFileController {
    private final JdbcTemplate jdbc;
    private final AttachmentStorage storage;

    ManualFileController(JdbcTemplate jdbc, AttachmentStorage storage) {
        this.jdbc = jdbc;
        this.storage = storage;
    }

    @GetMapping
    List<FileInfo> list(Principal principal, @PathVariable long productId, @PathVariable long manualId) {
        return listFiles(manualOwner(principal, productId, manualId, false), productId, manualId);
    }

    private List<FileInfo> listFiles(long ownerId, long productId, long manualId) {
        return jdbc.query("""
                SELECT id, name, media_type, size_bytes FROM manual_file
                WHERE owner_id = ? AND product_id = ? AND manual_id = ?
                ORDER BY sort_position NULLS LAST, id
                """, (row, index) -> new FileInfo(row.getString("id"), row.getString("name"),
                row.getString("media_type"), row.getLong("size_bytes")), ownerId, productId, manualId);
    }

    @PutMapping("/order")
    @Transactional
    public List<FileInfo> reorder(Principal principal, @PathVariable long productId, @PathVariable long manualId,
                                  @RequestBody FileOrder order) {
        long ownerId = manualOwner(principal, productId, manualId, true);
        List<Long> previous = order.previous();
        List<Long> desired = order.desired();
        if (previous == null || desired == null || desired.isEmpty() || desired.stream().anyMatch(Objects::isNull)
                || previous.size() != desired.size() || new HashSet<>(desired).size() != desired.size()
                || !new HashSet<>(previous).equals(new HashSet<>(desired))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        List<FileInfo> current = listFiles(ownerId, productId, manualId);
        List<Long> currentIds = current.stream().map(file -> Long.valueOf(file.id())).toList();
        if (currentIds.equals(desired)) {
            return current;
        }
        if (!currentIds.equals(previous)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        String ids = desired.stream().map(String::valueOf).collect(Collectors.joining(","));
        jdbc.update("""
                UPDATE manual_file f SET sort_position = ordered.position
                FROM unnest(string_to_array(?, ',')::bigint[]) WITH ORDINALITY AS ordered(id, position)
                WHERE f.id = ordered.id AND f.owner_id = ? AND f.product_id = ? AND f.manual_id = ?
                """, ids, ownerId, productId, manualId);
        return listFiles(ownerId, productId, manualId);
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    FileInfo upload(Principal principal, @PathVariable long productId, @PathVariable long manualId,
                    @RequestPart("file") MultipartFile file) throws IOException {
        long ownerId = manualOwner(principal, productId, manualId, false);
        return storage.store(MANUAL, file, stored -> jdbc.queryForObject("""
                INSERT INTO manual_file (owner_id, product_id, manual_id, storage_key, name, media_type, size_bytes)
                VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING id
                """, (row, index) -> new FileInfo(row.getString("id"), stored.name(), stored.mediaType(), stored.sizeBytes()),
                ownerId, productId, manualId, stored.key(), stored.name(), stored.mediaType(), stored.sizeBytes()));
    }

    @GetMapping("/{fileId}")
    ResponseEntity<Resource> read(Principal principal, @PathVariable long productId, @PathVariable long manualId,
                                  @PathVariable long fileId) {
        var file = jdbc.query("""
                SELECT f.storage_key, f.name, f.media_type FROM manual_file f
                JOIN sys_user u ON u.id = f.owner_id
                WHERE u.username = ? AND u.enabled AND f.product_id = ? AND f.manual_id = ? AND f.id = ?
                """, (row, index) -> new StoredFile(row.getObject("storage_key", UUID.class), row.getString("name"),
                row.getString("media_type")), principal.getName(), productId, manualId, fileId)
                .stream().findFirst().orElseThrow(ManualFileController::missing);
        return storage.read(MANUAL, file.key(), file.name(), file.mediaType());
    }

    private long manualOwner(Principal principal, long productId, long manualId, boolean lock) {
        return jdbc.query("""
                SELECT m.owner_id FROM manual m JOIN sys_user u ON u.id = m.owner_id
                WHERE u.username = ? AND u.enabled AND m.product_id = ? AND m.id = ?
                """ + (lock ? "FOR NO KEY UPDATE OF m" : ""),
                (row, index) -> row.getLong("owner_id"), principal.getName(), productId, manualId)
                .stream().findFirst().orElseThrow(ManualFileController::missing);
    }

    private static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    record FileOrder(List<Long> previous, List<Long> desired) {}
    record FileInfo(String id, String name, String mediaType, long sizeBytes) {}
    private record StoredFile(UUID key, String name, String mediaType) {}
}
