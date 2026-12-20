package com.morething.file;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

@Service
public class AttachmentStorage {
    private static final long MAX_SIZE = 10 * 1024 * 1024;
    private static final Set<String> MODEL_EXTENSIONS = Set.of("step", "stp", "stl", "obj", "3mf", "fcstd", "scad");
    private final Path root;

    public AttachmentStorage(@Value("${morething.files.path}") Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    public <T> T store(Collection collection, MultipartFile file, Function<Stored, T> register) throws IOException {
        return store(collection, file, false, register);
    }

    public <T> T storeSource(MultipartFile file, Function<Stored, T> register) throws IOException {
        return store(Collection.TECHNICAL_RESOURCE, file, true, register);
    }

    private <T> T store(Collection collection, MultipartFile file, boolean source, Function<Stored, T> register) throws IOException {
        if (file.isEmpty() || file.getSize() > MAX_SIZE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        String name = safeName(file.getOriginalFilename());
        String mediaType;
        if (collection == Collection.TECHNICAL_RESOURCE && name.toLowerCase(Locale.ROOT).matches(
                source ? ".*\\.(txt|md|json)" : ".*\\.(txt|md|json|ino|py|cpp|h|c)")) {
            if (file.getSize() > 200_000) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
            try {
                var content = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(file.getBytes()));
                if (content.chars().anyMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\t' && c != '\r')) {
                    throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
                }
            } catch (CharacterCodingException invalid) {
                throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
            }
            // Never render user-provided markup or JSON in the application origin.
            mediaType = "application/octet-stream";
        } else {
            try (var input = file.getInputStream()) {
                mediaType = identify(input.readNBytes(12), name, collection);
            }
            if (source && mediaType.equals("application/octet-stream")) {
                throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
            }
        }

        UUID key = UUID.randomUUID();
        Path folder = root.resolve(collection.folder);
        Path target = folder.resolve(key.toString());
        try {
            Files.createDirectories(folder);
            file.transferTo(target);
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCompletion(int status) {
                        if (status == STATUS_ROLLED_BACK) {
                            try {
                                Files.deleteIfExists(target);
                            } catch (IOException e) {
                                System.getLogger(AttachmentStorage.class.getName())
                                        .log(System.Logger.Level.WARNING, "Failed to clean up rolled-back attachment");
                            }
                        }
                    }
                });
            }
            return register.apply(new Stored(key, name, mediaType, file.getSize()));
        } catch (IOException | RuntimeException failure) {
            try {
                Files.deleteIfExists(target);
            } catch (IOException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
    }

    public ResponseEntity<Resource> read(Collection collection, UUID key, String name, String mediaType) {
        Resource resource = new FileSystemResource(root.resolve(collection.folder).resolve(key.toString()));
        if (!resource.isReadable()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var disposition = mediaType.startsWith("image/") ? ContentDisposition.inline() : ContentDisposition.attachment();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType(mediaType))
                .header("Content-Disposition", disposition.filename(name, StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .body(resource);
    }

    private static String identify(byte[] head, String name, Collection collection) {
        String signature = HexFormat.of().formatHex(head);
        if (signature.startsWith("89504e470d0a1a0a")) return "image/png";
        if (signature.startsWith("ffd8ff")) return "image/jpeg";
        if (signature.startsWith("52494646") && signature.endsWith("57454250")) return "image/webp";
        if (signature.startsWith("255044462d")) return "application/pdf";
        if (collection == Collection.TECHNICAL_RESOURCE && signature.startsWith("504b0304")
                && name.toLowerCase(Locale.ROOT).matches(".*\\.(zip|docx)")) return "application/octet-stream";
        int dot = name.lastIndexOf('.');
        if (collection == Collection.TECHNICAL_RESOURCE && dot >= 0
                && MODEL_EXTENSIONS.contains(name.substring(dot + 1).toLowerCase(Locale.ROOT))) {
            return "application/octet-stream";
        }
        throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
    }

    private static String safeName(String filename) {
        if (filename == null) return "附件";
        String name = filename.replaceAll("[\\p{Cntrl}/\\\\]", "_").strip();
        if (name.isEmpty()) return "附件";
        return name.codePoints().limit(200).collect(StringBuilder::new,
                StringBuilder::appendCodePoint, StringBuilder::append).toString();
    }

    public enum Collection {
        MANUAL("manual-files"), TECHNICAL_RESOURCE("technical-files");

        private final String folder;
        Collection(String folder) { this.folder = folder; }
    }

    public record Stored(UUID key, String name, String mediaType, long sizeBytes) {}
}
