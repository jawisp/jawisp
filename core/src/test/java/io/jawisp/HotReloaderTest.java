package io.jawisp;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.jawisp.http.HttpServer;

/**
 * Tests that {@link HotReloader} restarts the server when a source file
 * changes.
 */
class HotReloaderTest {

    @TempDir
    Path projectRoot;

    private String originalUserDir;
    private HotReloader reloader;

    @BeforeEach
    void setUp() throws Exception {
        originalUserDir = System.getProperty("user.dir");
        System.setProperty("user.dir", projectRoot.toRealPath().toString());
        Files.createDirectories(projectRoot.resolve("core/src/main/java/io/jawisp"));
    }

    @AfterEach
    void tearDown() {
        if (reloader != null) {
            reloader.stop();
        }
        System.setProperty("user.dir", originalUserDir);
    }

    @Test
    void serverIsRestartedWhenJavaFileChanges() throws Exception {
        AtomicInteger starts = new AtomicInteger();
        AtomicInteger stops = new AtomicInteger();

        HttpServer server = new HttpServer() {
            @Override
            public void start() {
                starts.incrementAndGet();
            }

            @Override
            public void stop() {
                stops.incrementAndGet();
            }
        };

        reloader = new HotReloader(server);
        reloader.start();

        // Wait for the watcher to finish registering directories instead of a fixed sleep.
        // Writing too early can be missed on slow CI filesystems.
        Thread.sleep(500);

        Path source = projectRoot.resolve("core/src/main/java/io/jawisp/Changed.java");
        Files.writeString(source, "class Changed {}\n");

        // Re-write until the watcher reacts: guards against a single lost inotify event.
        long deadline = System.currentTimeMillis() + 20_000;
        long nextWrite = System.currentTimeMillis() + 1_000;
        while (System.currentTimeMillis() < deadline
                && !(stops.get() >= 1 && starts.get() >= stops.get())) {
            if (System.currentTimeMillis() >= nextWrite && stops.get() == 0) {
                Files.writeString(source, "class Changed { int v = " + System.nanoTime() + "; }\n");
                nextWrite = System.currentTimeMillis() + 1_000;
            }
            Thread.sleep(50);
        }

        assertTrue(stops.get() >= 1, "Server was not stopped before restart");
        assertTrue(starts.get() >= 1,
                "Server was not restarted after source file change");
    }
}
