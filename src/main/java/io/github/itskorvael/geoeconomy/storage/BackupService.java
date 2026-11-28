package io.github.itskorvael.geoeconomy.storage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Stream;

/**
 * Copies the database into a {@code backups} folder, and keeps only the newest few. A copy is a consistent snapshot made by SQLite
 * itself on the storage thread, after every write queued before it, so it can be restored by replacing the database file
 * while the server is stopped.
 */
public final class BackupService {

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private final Path folder;
    private final String prefix;
    private final Storage storage;
    private final Logger logger;

    public BackupService(Path folder, String prefix, Storage storage, Logger logger) {
        this.folder = folder;
        this.prefix = prefix;
        this.storage = storage;
        this.logger = logger;
    }

    /** Makes a backup now; the future completes with its path (or fails). */
    public CompletableFuture<Path> backup(String label) {
        try {
            Files.createDirectories(folder);
        } catch (IOException e) {
            return CompletableFuture.failedFuture(e);
        }
        Path target = folder.resolve(prefix + "-" + STAMP.format(LocalDateTime.now()) + (label.isEmpty() ? "" : "-" + label) + ".db");
        int suffix = 1;
        while (Files.exists(target)) {
            target = folder.resolve(prefix + "-" + STAMP.format(LocalDateTime.now()) + (label.isEmpty() ? "" : "-" + label) + "-" + suffix++ + ".db");
        }
        Path file = target;
        return storage.backupTo(file).thenApply(done -> file);
    }

    /** Deletes the oldest backups so that at most {@code keep} remain. */
    public void prune(int keep) {
        try (Stream<Path> files = Files.list(folder)) {
            List<Path> mine = files.filter(p -> p.getFileName().toString().startsWith(prefix + "-") && p.getFileName().toString().endsWith(".db"))
                    .sorted(java.util.Comparator.comparing((Path p) -> p.getFileName().toString()).reversed()).toList();
            for (int i = Math.max(0, keep); i < mine.size(); i++) {
                Files.deleteIfExists(mine.get(i));
            }
        } catch (IOException e) {
            logger.log(Level.WARNING, "Could not prune old backups: " + e.getMessage());
        }
    }
}
