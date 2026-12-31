package io.jawisp.devtools;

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
import java.util.function.BooleanSupplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Watches the project's {@code src} directories for changes using the JVM
 * {@link WatchService} and reports changed {@code .java} files to a listener.
 *
 * <p>The watcher recursively registers all subdirectories and also registers
 * directories created at runtime, so new packages are picked up without a
 * restart of the watcher itself.</p>
 */
final class SourceWatcher implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(SourceWatcher.class);

    /**
     * Notified when a Java source file is created, modified or deleted.
     */
    @FunctionalInterface
    interface ChangeListener {
        void onSourceChange(Path changedFile);
    }

    /** Decides whether the watch loop should keep running. */
    private final BooleanSupplier active;

    private final ChangeListener listener;

    /** Discovered {@code <module>/src/main} directories of the project. */
    private final List<Path> srcMainDirs = new ArrayList<>();

    private volatile WatchService watcher;

    SourceWatcher(BooleanSupplier active, ChangeListener listener) {
        this.active = active;
        this.listener = listener;
    }

    /**
     * The {@code <module>/src/main} directories discovered during setup.
     */
    List<Path> srcMainDirs() {
        return srcMainDirs;
    }

    /**
     * Discovers the source directories and blocks, dispatching change events
     * to the listener while {@link #active} remains true.
     */
    void watch() {
        try {
            watcher = FileSystems.getDefault().newWatchService();
            Path workDir = Paths.get(System.getProperty("user.dir")).toRealPath();
            Path projectRoot = findProjectRoot(workDir);

            List<Path> srcDirs = findAllSrcDirs(projectRoot);
            for (Path srcDir : srcDirs) {
                if (isSrcMainDir(srcDir)) {
                    srcMainDirs.add(srcDir);
                }
            }

            for (Path srcDir : srcDirs) {
                registerRecursiveWatcher(srcDir);
            }

            watchEvents();
        } catch (IOException e) {
            log.error("Hot reload setup failed: {}", e.getMessage(), e);
        }
    }

    @Override
    public void close() {
        WatchService ws = watcher;
        if (ws != null) {
            try {
                ws.close();
            } catch (IOException e) {
                log.warn("Watcher close ignored: {}", e.getMessage());
            }
        }
    }

    /**
     * Walks up from the working directory to the highest ancestor that still
     * contains a {@code pom.xml}, i.e. the multi-module project root. Falls
     * back to the working directory itself when no such ancestor exists.
     *
     * @param start the working directory
     * @return the project root directory
     */
    static Path findProjectRoot(Path start) {
        Path root = start;
        Path parent = root.getParent();
        while (parent != null && Files.isRegularFile(parent.resolve("pom.xml"))) {
            root = parent;
            parent = root.getParent();
        }
        return root;
    }

    /**
     * Recursively finds all directories named {@code src/main} or
     * {@code src/test} under the project root.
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
                if (isBuildDir(dir)) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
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
     * Checks whether the directory is a build output or VCS directory that
     * should be skipped while scanning for sources.
     */
    private static boolean isBuildDir(Path dir) {
        String name = dir.getFileName() != null ? dir.getFileName().toString() : "";
        return name.equals("target") || name.equals("build")
                || name.equals(".git") || name.equals("node_modules");
    }

    /**
     * Recursively registers the WatchService for all subdirectories of a given directory.
     */
    private void registerRecursiveWatcher(Path rootDir) throws IOException {
        WatchService ws = watcher;
        Files.walkFileTree(rootDir, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs)
                    throws IOException {
                dir.register(ws,
                        StandardWatchEventKinds.ENTRY_CREATE,
                        StandardWatchEventKinds.ENTRY_MODIFY,
                        StandardWatchEventKinds.ENTRY_DELETE);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    /**
     * Processes events received by the WatchService until the watcher is
     * deactivated or interrupted.
     */
    private void watchEvents() {
        while (active.getAsBoolean()) {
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
     * Processes individual watch events and reports {@code .java} file
     * changes to the listener. Directories created at runtime are registered
     * so new packages are picked up.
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
            Path resolved = ((Path) key.watchable()).resolve(changed);

            if (kind == StandardWatchEventKinds.ENTRY_CREATE && Files.isDirectory(resolved)) {
                try {
                    registerRecursiveWatcher(resolved);
                    log.debug("Watching new directory: {}", resolved);
                } catch (IOException e) {
                    log.warn("Failed to watch new directory {}: {}", resolved, e.getMessage());
                }
                continue;
            }

            if (changed.toString().endsWith(".java")) {
                listener.onSourceChange(resolved);
            }
        }
    }

    /**
     * Checks if the given directory is a 'src/main' directory.
     */
    private static boolean isSrcMainDir(Path dir) {
        Path parent = dir.getParent();
        Path grandparent = parent != null ? parent.getParent() : null;
        return parent != null
            && grandparent != null
            && "src".equals(parent.getFileName().toString())
            && "main".equals(dir.getFileName().toString());
    }

    /**
     * Checks if the given directory is a 'src/test' directory.
     */
    private static boolean isSrcTestDir(Path dir) {
        Path parent = dir.getParent();
        Path grandparent = parent != null ? parent.getParent() : null;
        return parent != null
            && grandparent != null
            && "src".equals(parent.getFileName().toString())
            && "test".equals(dir.getFileName().toString());
    }
}
