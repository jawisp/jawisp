package io.jawisp;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.jawisp.http.HttpServer;

/**
 * The HotReloader class provides a mechanism for monitoring changes in Java
 * source files and restarting the server accordingly.
 * This is particularly useful during development to enable hot‑reloading of
 * code without manually stopping and starting the server.
 *
 * @author Taras Chornyi
 * @since 1.0.21
 */
public class HotReloader {

    private static final Logger log = LoggerFactory.getLogger(HotReloader.class);

    private final HttpServer server;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final Thread watcherThread;

    private volatile long lastChangeTime = 0;
    private static final long DEBOUNCE_MS = 100;
    private static final long RESTART_SETTLE_MS = 300;

    private WatchService watcher;

    /**
     * Constructor to initialize HotReloader with configuration and server instances.
     *
     * @param server The HTTP server instance
     */
    public HotReloader(HttpServer server) {
        this.server = server;
        this.watcherThread = new Thread(this::watchDevFiles, "HotReload");
        this.watcherThread.setDaemon(true);
    }

    /**
     * Starts the hot reloading mechanism.
     */
    public void start() {
        if (running.compareAndSet(false, true)) {
            watcherThread.start();
            log.debug("HotReloader fully activated");
        }
    }

    /**
     * Stops the hot reloading mechanism and cleans up resources.
     */
    public void stop() {
        running.set(false);
        watcherThread.interrupt();
        if (watcher != null) {
            try {
                watcher.close();
            } catch (IOException e) {
                log.warn("Watcher close ignored: {}", e.getMessage());
            }
        }
    }

    /**
     * Watches for changes in the project's src/main and src/test directories.
     */
    private void watchDevFiles() {
        try {
            watcher = FileSystems.getDefault().newWatchService();
            Path projectRoot = Paths.get(System.getProperty("user.dir")).toRealPath();

            List<Path> srcDirs = findAllSrcDirs(projectRoot);
            log.debug("Watching {} source directories for changes", srcDirs.size());

            for (Path srcDir : srcDirs) {
                registerRecursiveWatcher(srcDir, watcher);
            }

            watchEvents();
        } catch (IOException e) {
            log.error("Hot reload setup failed: {}", e.getMessage(), e);
        }
    }

    /**
     * Recursively finds all directories named 'src/main' or 'src/test' under the project root.
     *
     * @param projectRoot The root directory of the project
     * @return A list of paths to source directories
     * @throws IOException If an I/O error occurs while accessing files in the file system
     */
    private List<Path> findAllSrcDirs(Path projectRoot) throws IOException {
        List<Path> srcDirs = new ArrayList<>();
        Files.walkFileTree(projectRoot, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs)
                    throws IOException {
                if (isSrcMainDir(dir) || isSrcTestDir(dir)) {
                    srcDirs.add(dir.toRealPath());
                    log.debug("Found source directory: {}", dir);
                }
                return FileVisitResult.CONTINUE;
            }
        });
        return srcDirs;
    }

    /**
     * Recursively registers the WatchService for all subdirectories of a given directory.
     *
     * @param srcMainDir The directory to register
     * @param watcher    The WatchService instance
     * @throws IOException If an I/O error occurs while accessing files in the file system
     */
    private void registerRecursiveWatcher(Path srcMainDir, WatchService watcher) throws IOException {
        Files.walkFileTree(srcMainDir, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs)
                    throws IOException {
                dir.register(watcher,
                        StandardWatchEventKinds.ENTRY_CREATE,
                        StandardWatchEventKinds.ENTRY_MODIFY,
                        StandardWatchEventKinds.ENTRY_DELETE);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    /**
     * Processes events received by the WatchService.
     */
    private void watchEvents() {
        while (running.get()) {
            try {
                WatchKey key = watcher.poll(500, TimeUnit.MILLISECONDS);
                if (key != null) {
                    processEvents(key);
                    key.reset();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                log.warn("Watch event error: {}", e.getMessage());
            }
        }
    }

    /**
     * Processes individual watch events. Triggers a server restart when a
     * relevant source file is created, modified or deleted, and registers
     * newly created subdirectories so new packages are picked up.
     *
     * @param key The WatchKey instance containing the events
     */
    private void processEvents(WatchKey key) {
        for (WatchEvent<?> event : key.pollEvents()) {
            var kind = event.kind();
            if (kind == StandardWatchEventKinds.OVERFLOW) {
                continue;
            }

            Path changed = (Path) event.context();

            if (kind == StandardWatchEventKinds.ENTRY_CREATE) {
                Path resolved = ((Path) key.watchable()).resolve(changed);
                if (Files.isDirectory(resolved)) {
                    try {
                        registerRecursiveWatcher(resolved, watcher);
                        log.debug("Watching new directory: {}", resolved);
                    } catch (IOException e) {
                        log.warn("Failed to watch new directory {}: {}", resolved, e.getMessage());
                    }
                    continue;
                }
            }

            if (changed.toString().endsWith(".java")) {
                long now = System.currentTimeMillis();
                if (now - lastChangeTime > DEBOUNCE_MS) {
                    log.info("Hot reload detected: {}", changed);
                    lastChangeTime = now;
                    restartServer();
                }
            }
        }
    }

    /**
     * Stops the server and starts it again, giving the event loops a brief
     * grace period to release the port before re-binding.
     */
    private void restartServer() {
        try {
            server.stop();
        } catch (Exception e) {
            log.warn("Server stop during reload: {}", e.getMessage());
        }
        try {
            Thread.sleep(RESTART_SETTLE_MS);
            server.start();
            log.info("Server restarted after hot reload");
        } catch (Exception e) {
            log.error("Server restart failed: {}", e.getMessage(), e);
        }
    }

    /**
     * Checks if the given directory is a 'src/main' directory.
     *
     * @param dir The directory to check
     * @return True if the directory is named 'src/main', false otherwise
     */
    private boolean isSrcMainDir(Path dir) {
        Path parent = dir.getParent();
        Path grandparent = parent != null ? parent.getParent() : null;
        return parent != null
            && grandparent != null
            && "src".equals(parent.getFileName().toString())
            && "main".equals(dir.getFileName().toString());
    }

    /**
     * Checks if the given directory is a 'src/test' directory.
     *
     * @param dir The directory to check
     * @return True if the directory is named 'src/test', false otherwise
     */
    private boolean isSrcTestDir(Path dir) {
        Path parent = dir.getParent();
        Path grandparent = parent != null ? parent.getParent() : null;
        return parent != null
            && grandparent != null
            && "src".equals(parent.getFileName().toString())
            && "test".equals(dir.getFileName().toString());
    }
}