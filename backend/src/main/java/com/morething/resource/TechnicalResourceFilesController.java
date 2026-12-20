package com.morething.resource;

import com.morething.file.AttachmentStorage;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.security.Principal;
import java.util.List;
import java.util.UUID;

import static com.morething.file.AttachmentStorage.Collection.TECHNICAL_RESOURCE;

@RestController
@RequestMapping("/api/v1/resources/{resourceId}/files")
class TechnicalResourceFilesController {
    private final JdbcTemplate jdbc;
    private final AttachmentStorage storage;

    TechnicalResourceFilesController(JdbcTemplate jdbc, AttachmentStorage storage) {
        this.jdbc = jdbc;
        this.storage = storage;
    }

    @GetMapping
    List<FileInfo> list(Principal principal, @PathVariable long resourceId,
                        @RequestParam(required = false) Long componentId) {
        long ownerId = owner(principal, resourceId);
        if (componentId != null && jdbc.queryForList("""
                SELECT component_id FROM component_resource WHERE owner_id = ? AND component_id = ? AND resource_id = ?
                """, Long.class, ownerId, componentId, resourceId).isEmpty()) throw missing();
        return jdbc.query("""
                SELECT id, name, media_type, size_bytes, label FROM technical_resource_file f
                WHERE owner_id = ? AND resource_id = ? AND NOT EXISTS (
                    SELECT FROM component_photo_removal r WHERE r.owner_id = f.owner_id
                    AND r.file_id = f.id AND r.component_id = ?) ORDER BY id
                """, (row, index) -> new FileInfo(row.getString("id"), row.getString("name"),
                row.getString("media_type"), row.getLong("size_bytes"), row.getString("label")), ownerId, resourceId, componentId);
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    FileInfo upload(Principal principal, @PathVariable long resourceId, @RequestPart("file") MultipartFile file,
                    @RequestParam(defaultValue = "") String label) throws IOException {
        long ownerId = owner(principal, resourceId);
        String caption = label.strip();
        if (caption.length() > 120 || caption.indexOf(0) >= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return storage.store(TECHNICAL_RESOURCE, file, stored -> jdbc.queryForObject("""
                INSERT INTO technical_resource_file (owner_id, resource_id, storage_key, name, media_type, size_bytes, label)
                VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING id
                """, (row, index) -> new FileInfo(row.getString("id"), stored.name(), stored.mediaType(), stored.sizeBytes(),
                caption), ownerId, resourceId, stored.key(), stored.name(), stored.mediaType(), stored.sizeBytes(), caption));
    }

    @GetMapping("/{fileId}")
    ResponseEntity<Resource> read(Principal principal, @PathVariable long resourceId, @PathVariable long fileId) {
        long ownerId = owner(principal, resourceId);
        StoredFile file = jdbc.query("""
                SELECT storage_key, name, media_type FROM technical_resource_file
                WHERE owner_id = ? AND resource_id = ? AND id = ?
                """, (row, index) -> new StoredFile(row.getObject("storage_key", UUID.class),
                row.getString("name"), row.getString("media_type")), ownerId, resourceId, fileId)
                .stream().findFirst().orElseThrow(TechnicalResourceFilesController::missing);
        return storage.read(TECHNICAL_RESOURCE, file.key(), file.name(), file.mediaType());
    }

    private long owner(Principal principal, long resourceId) {
        return jdbc.query("""
                SELECT r.owner_id FROM technical_resource r JOIN sys_user u ON u.id = r.owner_id
                WHERE u.username = ? AND u.enabled AND r.id = ?
                """, (row, index) -> row.getLong("owner_id"), principal.getName(), resourceId)
                .stream().findFirst().orElseThrow(TechnicalResourceFilesController::missing);
    }

    private static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    record FileInfo(String id, String name, String mediaType, long sizeBytes, String label) {}
    private record StoredFile(UUID key, String name, String mediaType) {}
}
