package io.jawisp.devtools;

import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.jawisp.http.HttpServer;

/**
 * The HotReloader class provides a development mechanism for monitoring
 * changes in Java source files, recompiling them and restarting the running
 * application.
 *
 * <p>On a source change the reloader:</p>
 * <ol>
 *   <li>recompiles all {@code src/main/java} sources into
 *       {@code target/classes} ({@link SourceCompiler}),</li>
 *   <li>stops the current watcher and the HTTP server,</li>
 *   <li>creates a fresh child-first classloader over the recompiled classes
 *       and re-runs the application's {@code main} method
 *       ({@link MainClassDetector}, {@link ApplicationRelauncher}), which
 *       starts a new server (and a new reloader) with the updated code.</li>
 * </ol>
 *
 * <p>If the system Java compiler is unavailable or no main class can be
 * detected, the reloader falls back to restarting the server only. This is
 * particularly useful during development to enable hot-reloading of code
 * without manually stopping and starting the application.</p>
 *
 * <p>The heavy lifting is delegated to package-private collaborators:</p>
 * <ul>
 *   <li>{@link SourceWatcher} - file system watching,</li>
 *   <li>{@link SourceCompiler} - incremental recompilation,</li>
 *   <li>{@link MainClassDetector} - main class detection,</li>
 *   <li>{@link ApplicationRelauncher} - classloader-based restart.</li>
 * </ul>
 *
 * @author Taras Chornyi
 * @since 1.0.27
 */
public class HotReloader {

    private static final Logger log = LoggerFactory.getLogger(HotReloader.class);

    private static final long DEBOUNCE_MS = 100;
    private static final long RESTART_SETTLE_MS = 300;

    private final HttpServer server;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean restarting = new AtomicBoolean(false);
    private final Thread watcherThread;

    private volatile long lastChangeTime = 0;

    private volatile SourceWatcher watcher;

    private final SourceCompiler compiler = new SourceCompiler();
    private final MainClassDetector mainClassDetector = new MainClassDetector();
    private final ApplicationRelauncher relauncher = new ApplicationRelauncher();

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
        SourceWatcher w = watcher;
        if (w != null) {
            w.close();
        }
    }

    /**
     * Creates the source watcher and blocks dispatching change events until
     * the reloader is stopped.
     */
    private void watchDevFiles() {
        SourceWatcher w = new SourceWatcher(running::get, this::onSourceChange);
        watcher = w;
        w.watch();
    }

    /**
     * Debounces source change events and triggers a full restart.
     *
     * @param changedFile the changed {@code .java} file
     */
    private void onSourceChange(java.nio.file.Path changedFile) {
        long now = System.currentTimeMillis();
        if (now - lastChangeTime > DEBOUNCE_MS) {
            log.info("Hot reload detected: {}", changedFile.getFileName());
            lastChangeTime = now;
            restart(changedFile);
        }
    }

    /**
     * Recompiles the module owning the changed file and restarts the
     * application. If the application's main class cannot be detected, only
     * the server is restarted (legacy behaviour).
     *
     * @param changedFile the changed {@code .java} file that triggered the reload
     */
    private void restart(java.nio.file.Path changedFile) {
        if (!restarting.compareAndSet(false, true)) {
            return;
        }
        try {
            SourceWatcher w = watcher;
            var srcMainDirs = w != null ? w.srcMainDirs() : java.util.List.<java.nio.file.Path>of();

            if (!compiler.recompile(srcMainDirs, changedFile)) {
                log.error("Compilation failed - keeping the previously running code");
                return;
            }

            // Stop this watcher; a fresh one is started by the restarted application.
            running.set(false);

            stopServerQuietly();
            Thread.sleep(RESTART_SETTLE_MS);

            String mainClass = mainClassDetector.detect(srcMainDirs);
            if (mainClass != null) {
                relauncher.relaunch(mainClass, srcMainDirs);
            } else {
                server.start();
                log.info("Server restarted after hot reload");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.error("Hot reload restart failed: {}", e.getMessage(), e);
        } finally {
            restarting.set(false);
        }
    }

    private void stopServerQuietly() {
        try {
            server.stop();
        } catch (Exception e) {
            log.warn("Server stop during reload: {}", e.getMessage());
        }
    }
}
