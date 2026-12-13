package com.example.documentocr.store;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import com.example.documentocr.config.AppProperties;
import com.example.documentocr.dto.AnalysisResponse;
import com.example.documentocr.dto.PageResult;
import com.example.documentocr.exception.DocumentNotFoundException;
import com.example.documentocr.exception.DocumentNotReadyException;
import com.example.documentocr.exception.InvalidRequestException;
import com.example.documentocr.exception.StorageException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

@Component
public class DocumentStore {
    private static final Logger log = LoggerFactory.getLogger(DocumentStore.class);
    private static final boolean POSIX = FileSystems.getDefault().supportedFileAttributeViews().contains("posix");
    private static final Set<PosixFilePermission> DIR_PERMISSIONS = PosixFilePermissions.fromString("rwx------");
    private static final Set<PosixFilePermission> FILE_PERMISSIONS = PosixFilePermissions.fromString("rw-------");
    private final Path dir;
    private final Duration ttl;
    private final long cleanupMinutes;
    private final ObjectMapper mapper;
    private final ScheduledExecutorService scheduler;
    public DocumentStore(AppProperties props, ObjectMapper mapper, @Qualifier("keepAliveScheduler") ScheduledExecutorService scheduler) {
        String configured = props.store().dir();
        Path base = configured == null || configured.isBlank() ? Path.of(System.getProperty("java.io.tmpdir"), "documentocr-store") : Path.of(configured);
        this.dir = base.toAbsolutePath();
        this.ttl = Duration.ofMinutes(props.store().ttlMinutes());
        this.cleanupMinutes = props.store().cleanupMinutes();
        this.mapper = mapper;
        this.scheduler = scheduler;
    }
    @PostConstruct
    void init() {
        try {
            if (POSIX) {
                Files.createDirectories(dir, PosixFilePermissions.asFileAttribute(DIR_PERMISSIONS));
                Files.setPosixFilePermissions(dir, DIR_PERMISSIONS);
            } else {
                Files.createDirectories(dir);
                log.warn("Store folder permissions cannot be restricted on this file system: {}", dir);
            }
        } catch (IOException e) {
            throw new IllegalStateException("Cannot create or secure text store directory " + dir, e);
        }
        sweep();
        scheduler.scheduleWithFixedDelay(this::sweep, cleanupMinutes, cleanupMinutes, TimeUnit.MINUTES);
        log.info("Text store at {} (kept for {} minutes)", dir, ttl.toMinutes());
    }
    public void save(AnalysisResponse doc) {
        Path target = fileFor(doc.documentId());
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        AnalysisResponse toWrite = new AnalysisResponse(doc.documentId(), doc.status(), doc.pageCount(), doc.createdAt(), Instant.now().plus(ttl), doc.pages());
        try {
            mapper.writeValue(tmp.toFile(), toWrite);
            if (POSIX) {
                Files.setPosixFilePermissions(tmp, FILE_PERMISSIONS);
            }
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            deleteQuietly(tmp);
            throw new StorageException("Server could not store the extracted text", e);
        }
    }
    public AnalysisResponse load(String id) {
        Path file = fileFor(id);
        if (!Files.isRegularFile(file)) {
            throw notFound();
        }
        if (isExpired(file)) {
            deleteQuietly(file);
            throw notFound();
        }
        try (InputStream in = Files.newInputStream(file)) {
            return mapper.readValue(in, AnalysisResponse.class);
        } catch (NoSuchFileException e) {
            throw notFound();
        } catch (IOException e) {
            throw new StorageException("Stored text could not be read", e);
        }
    }
    public boolean delete(String id) {
        Path file = fileFor(id);
        try {
            return Files.deleteIfExists(file);
        } catch (IOException e) {
            throw new StorageException("Stored text could not be deleted", e);
        }
    }
    public void discard(String id) {
        try {
            deleteQuietly(fileFor(id));
        } catch (RuntimeException e) {
            log.warn("Could not discard {}: {}", id, e.getMessage());
        }
    }
    public String loadText(String id) {
        AnalysisResponse doc = load(id);
        if (AnalysisResponse.PROCESSING.equals(doc.status())) {
            throw new DocumentNotReadyException("Text extraction is still in progress");
        }
        StringBuilder out = new StringBuilder();
        for (PageResult page : doc.pages()) {
            if (!PageResult.OK.equals(page.status())) {
                continue;
            }
            if (!out.isEmpty()) {
                out.append("\n\n");
            }
            out.append("--- page ").append(page.page()).append(" ---\n").append(page.text());
        }
        return out.toString();
    }
    void sweep() {
        Instant cutoff = Instant.now().minus(ttl);
        try (Stream<Path> files = Files.list(dir)) {
            files.filter(Files::isRegularFile).filter(DocumentStore::isStoreFile).forEach(f -> {
                try {
                    if (Files.getLastModifiedTime(f).toInstant().isBefore(cutoff)) {
                        Files.deleteIfExists(f);
                        log.info("Expired text removed: {}", f.getFileName());
                    }
                } catch (IOException e) {
                    log.warn("Could not remove {}: {}", f.getFileName(), e.getMessage());
                }
            });
        } catch (IOException | RuntimeException e) {
            log.warn("Text store cleanup failed: {}", e.getMessage());
        }
    }
    private static boolean isStoreFile(Path file) {
        String name = file.getFileName().toString();
        return name.endsWith(".json") || name.endsWith(".json.tmp");
    }
    private boolean isExpired(Path file) {
        try {
            return Files.getLastModifiedTime(file).toInstant().plus(ttl).isBefore(Instant.now());
        } catch (IOException e) {
            return false;
        }
    }
    private Path fileFor(String id) {
        UUID uuid;
        try {
            uuid = UUID.fromString(id);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new InvalidRequestException("Invalid document id");
        }
        return dir.resolve(uuid + ".json");
    }
    private static DocumentNotFoundException notFound() {
        return new DocumentNotFoundException("Document not found or expired");
    }
    private static void deleteQuietly(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            log.warn("Could not delete {}: {}", file, e.getMessage());
        }
    }
}