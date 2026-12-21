package design.patterns.factory.browser;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.openqa.selenium.remote.RemoteWebDriver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The folder a browser downloads into: one per browser the framework starts, under one folder per run.
 *
 * <p>It used to be {@code downloads/<id of the thread that built the options>}. The pool builds its first drivers
 * together, on the thread that starts it, so they all shared one folder (and collided on equal file names, the thing
 * the thread id was meant to prevent); a driver is later used by whichever thread borrows it, so the id said nothing
 * about who downloads into it; a thread that runs many tests found the files of the earlier ones; and thread ids repeat
 * from one run to the next, so a test could find last week's file and pass.
 *
 * <p>Now each browser gets {@code downloads/<run>/browser-<n>}, and a test asks for its own with
 * {@code getDownloadDirectory()} on {@code SeleniumBase}. The pool empties the folder when a driver is handed out again.
 * Folders of earlier runs are left alone: delete {@code downloads/} whenever you like.
 */
public final class DownloadFolders {

    private static final Logger logger = LoggerFactory.getLogger(DownloadFolders.class);

    /** One folder per run: start time and process id, so two runs (or two JVMs of one run) never share one. */
    private static final String RUN = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").format(LocalDateTime.now())
            + "-" + ProcessHandle.current().pid();

    private static final AtomicInteger NEXT = new AtomicInteger();
    private static final Map<RemoteWebDriver, Path> FOLDERS = Collections.synchronizedMap(new WeakHashMap<>());

    private DownloadFolders() {
    }

    /** Creates the folder for the next browser. */
    static Path newFolder() {
        Path folder = Path.of(System.getProperty("user.dir"), "downloads", RUN, "browser-" + NEXT.incrementAndGet());
        try {
            Files.createDirectories(folder);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot create the download folder " + folder, e);
        }
        return folder;
    }

    /** Remembers which folder {@code driver} downloads into. */
    static void register(RemoteWebDriver driver, Path folder) {
        if (driver != null && folder != null) {
            FOLDERS.put(driver, folder);
        }
    }

    /** The folder {@code driver} downloads into; empty for a browser the framework did not start locally (a Grid session). */
    public static Optional<Path> of(RemoteWebDriver driver) {
        return driver == null ? Optional.empty() : Optional.ofNullable(FOLDERS.get(driver));
    }

    /** Deletes what an earlier test downloaded, keeping the folder. Never throws: a file Chrome still holds stays. */
    public static void clear(RemoteWebDriver driver) {
        Optional<Path> folder = of(driver);
        if (folder.isEmpty() || !Files.isDirectory(folder.get())) {
            return;
        }
        try {
            Files.walkFileTree(folder.get(), new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    deleteQuietly(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path dir, IOException exc) {
                    if (!dir.equals(folder.get())) {
                        deleteQuietly(dir);
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException | RuntimeException e) {
            logger.debug("Could not empty the download folder {}: {}", folder.get(), e.getMessage());
        }
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException | RuntimeException e) {
            logger.debug("Could not delete {}: {}", path, e.getMessage());
        }
    }
}
