package com.morething.resource;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.morething.file.AttachmentStorage;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

@Service
class RichBody {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final JdbcTemplate jdbc;
    private final AttachmentStorage storage;

    RichBody(JdbcTemplate jdbc, AttachmentStorage storage) {
        this.jdbc = jdbc;
        this.storage = storage;
    }

    record Run(String text, boolean bold, boolean italic, boolean underline) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Block(String type, List<Run> runs, String text, String language, String fileId, List<List<String>> rows) {}

    static JsonNode parse(String json) {
        if (json == null) return null;
        try {
            return JSON.readTree(json);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid note block");
    }

    private static String value(String s, int limit) {
        if (s == null || s.length() > limit || s.indexOf(0) >= 0) throw invalid();
        return s;
    }

    String plain(List<Block> blocks) {
        if (blocks == null || blocks.isEmpty() || blocks.size() > 200) throw invalid();
        StringBuilder content = new StringBuilder();
        int spans = 0;
        for (Block b : blocks) {
            if (b == null || b.type() == null) throw invalid();
            if (!content.isEmpty()) content.append('\n');
            switch (b.type()) {
                case "paragraph", "heading", "quote" -> {
                    if (b.runs() == null || (spans += b.runs().size()) > 2000) throw invalid();
                    for (Run run : b.runs()) {
                        if (run == null) throw invalid();
                        content.append(value(run.text(), 30000));
                    }
                }
                case "code" -> {
                    value(b.language(), 32);
                    content.append(value(b.text(), 30000));
                }
                case "image" -> {
                    value(b.fileId(), 32);
                    content.append(value(b.text(), 240));
                }
                case "table" -> {
                    if (b.rows() == null || b.rows().isEmpty() || b.rows().size() > 100 || b.rows().getFirst() == null)
                        throw invalid();
                    int columns = b.rows().getFirst().size();
                    if (columns < 1 || columns > 16) throw invalid();
                    for (var row : b.rows()) {
                        if (row == null || row.size() != columns) throw invalid();
                        content.append(row.stream().map(cell -> value(cell, 2000)).collect(Collectors.joining("\t"))).append('\n');
                    }
                }
                default -> throw invalid();
            }
            if (content.length() > 30000) throw invalid();
        }
        return content.toString();
    }

    String save(long owner, long resource, List<Block> blocks, List<MultipartFile> images) throws IOException {
        if (images.size() > 32 || images.stream().mapToLong(MultipartFile::getSize).sum() > 10 * 1024 * 1024)
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
        var saved = new ArrayList<Block>();
        int upload = 0;
        for (Block b : blocks) {
            switch (b.type()) {
                case "image" -> {
                    String file = b.fileId();
                    if (file.equals("new:" + upload) && upload < images.size()) {
                        file = upload(owner, resource, images.get(upload++));
                    } else {
                        if (!file.matches("[1-9][0-9]{0,18}")) throw invalid();
                        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                                SELECT EXISTS(SELECT FROM technical_resource_file
                                    WHERE owner_id = ? AND resource_id = ? AND id::text = ? AND media_type LIKE 'image/%')
                                """, Boolean.class, owner, resource, file)))
                            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
                    }
                    saved.add(new Block("image", null, b.text(), null, file, null));
                }
                case "table" -> saved.add(new Block("table", null, null, null, null, b.rows()));
                case "code" -> saved.add(new Block("code", null, b.text(), b.language(), null, null));
                default -> saved.add(new Block(b.type(), b.runs(), null, null, null, null));
            }
        }
        if (upload != images.size()) throw invalid();
        return JSON.writeValueAsString(saved);
    }

    private String upload(long owner, long resource, MultipartFile file) throws IOException {
        return storage.store(AttachmentStorage.Collection.TECHNICAL_RESOURCE, file, stored -> {
            if (!stored.mediaType().startsWith("image/")) throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
            return jdbc.queryForObject("""
                    INSERT INTO technical_resource_file(owner_id, resource_id, storage_key, name, media_type, size_bytes)
                    VALUES (?, ?, ?, ?, ?, ?) RETURNING id::text
                    """, String.class, owner, resource, stored.key(), stored.name(), stored.mediaType(), stored.sizeBytes());
        });
    }
}
