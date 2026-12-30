package io.jawisp.devtools;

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
 * Tests that {@link HotReloader} recompiles sources and restarts the
 * application (or at least the server as a fallback) when a source file
 * changes.
 */
class HotReloaderTest {

    @TempDir
    Path projectRoot;

    private String originalUserDir;
    private String originalMarker;
    private HotReloader reloader;

    @BeforeEach
    void setUp() throws Exception {
        originalUserDir = System.getProperty("user.dir");
        originalMarker = System.getProperty("jawisp.test.marker");
        System.setProperty("user.dir", projectRoot.toRealPath().toString());
        Files.createDirectories(projectRoot.resolve("module/src/main/java/io/jawisp"));
    }

    @AfterEach
    void tearDown() {
        if (reloader != null) {
            reloader.stop();
        }
        System.setProperty("user.dir", originalUserDir);
        if (originalMarker != null) {
            System.setProperty("jawisp.test.marker", originalMarker);
        } else {
            System.clearProperty("jawisp.test.marker");
        }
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

        Path source = projectRoot.resolve("module/src/main/java/io/jawisp/Changed.java");
        Files.writeString(source, "class Changed {}\n");

        // Re-write until the watcher reacts: guards against a single lost inotify event.
        long deadline = System.currentTimeMillis() + 20_000;
        long nextWrite = System.currentTimeMillis() + 1_000;
        while (System.currentTimeMillis() < deadline
                && !(stops.get() >= 1 && starts.get() >= stops.get())) {
            if (System.currentTimeMillis() >= nextWrite && stops.get() == 0) {
                Files.writeString(source, "class Changed { String v = \"" + System.nanoTime() + "\"; }\n");
                nextWrite = System.currentTimeMillis() + 1_000;
            }
            Thread.sleep(50);
        }

        assertTrue(stops.get() >= 1, "Server was not stopped before restart");
        assertTrue(starts.get() >= 1,
                "Server was not restarted after source file change");
    }

    @Test
    void applicationMainIsReExecutedWithRecompiledCode() throws Exception {
        Path marker = projectRoot.resolve("marker.txt");
        System.setProperty("jawisp.test.marker", marker.toString());

        Path src = projectRoot.resolve("module/src/main/java/com/example");
        Files.createDirectories(src);

        // Application with a main method: on restart (new classloader, fresh
        // bytecode) it writes the marker file.
        Files.writeString(src.resolve("App.java"), """
                package com.example;
                import java.nio.file.Files;
                import java.nio.file.Paths;
                public class App {
                    public static void main(String[] args) throws Exception {
                        Files.writeString(Paths.get(System.getProperty("jawisp.test.marker")),
                                "restarted:" + Handler.VERSION);
                    }
                }
                """);
        Files.writeString(src.resolve("Handler.java"),
                "package com.example;\nclass Handler { static final int VERSION = 1; }\n");

        reloader = new HotReloader(new HttpServer() {
            @Override
            public void start() {
            }

            @Override
            public void stop() {
            }
        });
        reloader.start();

        Thread.sleep(500);

        // Change the "handler" code and re-write until the watcher reacts.
        Files.writeString(src.resolve("Handler.java"),
                "package com.example;\nclass Handler { static final int VERSION = 2; }\n");

        long deadline = System.currentTimeMillis() + 20_000;
        long nextWrite = System.currentTimeMillis() + 1_000;
        while (System.currentTimeMillis() < deadline && !Files.exists(marker)) {
            if (System.currentTimeMillis() >= nextWrite) {
                Files.writeString(src.resolve("Handler.java"),
                        "package com.example;\nclass Handler { static final int VERSION = 3; }\n");
                nextWrite = System.currentTimeMillis() + 1_000;
            }
            Thread.sleep(50);
        }

        assertTrue(Files.exists(marker),
                "Application main was not re-executed after source change");
        String content = Files.readString(marker);
        assertTrue(content.startsWith("restarted:"),
                "Application was not restarted with recompiled code: " + content);
    }
}
