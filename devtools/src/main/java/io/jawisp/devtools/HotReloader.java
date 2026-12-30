package io.jawisp.devtools;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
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
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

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
 *       {@code target/classes},</li>
 *   <li>stops the current watcher and the HTTP server,</li>
 *   <li>creates a fresh child-first classloader over the recompiled classes
 *       and re-runs the application's {@code main} method, which starts a new
 *       server (and a new reloader) with the updated code.</li>
 * </ol>
 *
 * <p>If the system Java compiler is unavailable or no main class can be
 * detected, the reloader falls back to restarting the server only. This is
 * particularly useful during development to enable hot-reloading of code
 * without manually stopping and starting the application.</p>
 *
 * @author Taras Chornyi
 * @since 1.0.27
 */
public class HotReloader {

    private static final Logger log = LoggerFactory.getLogger(HotReloader.class);

    private static final String MAIN_METHOD_NAME = "main";
    private static final String MAIN_METHOD_DESCRIPTOR = "([Ljava/lang/String;)V";

    private final HttpServer server;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean restarting = new AtomicBoolean(false);
    private final Thread watcherThread;

    private volatile long lastChangeTime = 0;
    private static final long DEBOUNCE_MS = 100;
    private static final long RESTART_SETTLE_MS = 300;

    private WatchService watcher;

    /** Discovered {@code <module>/src/main} directories of the project. */
    private final List<Path> srcMainDirs = new ArrayList<>();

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
            for (Path srcDir : srcDirs) {
                if (isSrcMainDir(srcDir)) {
                    srcMainDirs.add(srcDir);
                }
            }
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
     * Processes individual watch events. Triggers a full application restart
     * when a relevant source file is created, modified or deleted, and
     * registers newly created subdirectories so new packages are picked up.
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
                    restart();
                }
            }
        }
    }

    /**
     * Recompiles the project sources and restarts the application. If the
     * application's main class cannot be detected, only the server is
     * restarted (legacy behaviour).
     */
    private void restart() {
        if (!restarting.compareAndSet(false, true)) {
            return;
        }
        try {
            if (!recompile()) {
                log.error("Compilation failed - keeping the previously running code");
                return;
            }

            // Stop this watcher; a fresh one is started by the restarted application.
            running.set(false);

            stopServerQuietly();
            Thread.sleep(RESTART_SETTLE_MS);

            String mainClass = detectMainClass();
            if (mainClass != null) {
                restartApplication(mainClass);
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

    /**
     * Recompiles all sources under every discovered {@code src/main/java}
     * directory into the corresponding {@code target/classes} directory.
     *
     * @return true if compilation succeeded (or no compiler is needed)
     */
    private boolean recompile() {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            log.warn("No system Java compiler available (JRE?) - restarting without recompilation");
            return true;
        }

        String classpath = buildClasspath();
        boolean ok = true;

        for (Path srcMain : srcMainDirs) {
            List<File> sources = collectSources(srcMain);
            if (sources.isEmpty()) {
                continue;
            }
            Path output = moduleRoot(srcMain).resolve("target").resolve("classes");

            List<String> options = new ArrayList<>();
            options.add("-classpath");
            options.add(classpath);
            options.add("-d");
            options.add(output.toString());

            DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
            try (StandardJavaFileManager fileManager =
                         compiler.getStandardFileManager(diagnostics, null, null)) {
                Iterable<? extends JavaFileObject> compilationUnits =
                        fileManager.getJavaFileObjects(sources.toArray(File[]::new));
                var task = compiler.getTask(null, fileManager, diagnostics,
                        options, null, compilationUnits);
                if (!task.call()) {
                    ok = false;
                    for (Diagnostic<? extends JavaFileObject> d : diagnostics.getDiagnostics()) {
                        if (d.getKind() == Diagnostic.Kind.ERROR) {
                            log.error("{}: {}", d.getSource() != null ? d.getSource().getName() : "?",
                                    d.getMessage(null));
                        }
                    }
                }
            } catch (IOException e) {
                log.error("Compilation manager error: {}", e.getMessage());
                ok = false;
            }
        }
        return ok;
    }

    /**
     * Builds the compiler classpath: the current JVM classpath plus every
     * URL visible from the classloader chain of this class (covers execution
     * inside Maven with isolated classloaders) plus all module output
     * directories.
     */
    private String buildClasspath() {
        Set<String> entries = new LinkedHashSet<>();

        String jvmClasspath = System.getProperty("java.class.path");
        if (jvmClasspath != null) {
            for (String entry : jvmClasspath.split(File.pathSeparator)) {
                if (!entry.isBlank()) {
                    entries.add(new File(entry).getAbsolutePath());
                }
            }
        }

        for (ClassLoader cl = HotReloader.class.getClassLoader(); cl != null; cl = cl.getParent()) {
            if (cl instanceof URLClassLoader urlClassLoader) {
                for (URL url : urlClassLoader.getURLs()) {
                    try {
                        entries.add(new File(url.toURI()).getAbsolutePath());
                    } catch (Exception ignored) {
                        // Not a file: URL - skip
                    }
                }
            }
        }

        for (Path srcMain : srcMainDirs) {
            entries.add(moduleRoot(srcMain).resolve("target").resolve("classes").toAbsolutePath().toString());
        }

        return String.join(File.pathSeparator, entries);
    }

    /**
     * Collects all {@code .java} source files below the given {@code src/main} directory.
     */
    private List<File> collectSources(Path srcMain) {
        List<File> sources = new ArrayList<>();
        try {
            Files.walkFileTree(srcMain, new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (file.toString().endsWith(".java")) {
                        sources.add(file.toFile());
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            log.warn("Failed to scan sources in {}: {}", srcMain, e.getMessage());
        }
        return sources;
    }

    /**
     * Detects the application's main class by scanning the compiled output
     * directories for a {@code public static void main(String[])} method. The
     * check is done on class file bytes, so no classes are loaded.
     *
     * @return the detected main class name, or {@code null} if none found
     */
    private String detectMainClass() {
        List<String> candidates = new ArrayList<>();
        for (Path srcMain : srcMainDirs) {
            Path classesDir = moduleRoot(srcMain).resolve("target").resolve("classes");
            if (!Files.isDirectory(classesDir)) {
                continue;
            }
            try (var paths = Files.walk(classesDir)) {
                for (Path path : (Iterable<Path>) paths::iterator) {
                    if (!path.toString().endsWith(".class")) {
                        continue;
                    }
                    String className = className(classesDir.relativize(path));
                    if (className.contains("$") || className.endsWith("module-info")
                            || className.endsWith("package-info")) {
                        continue;
                    }
                    if (hasMainMethod(path)) {
                        candidates.add(className);
                    }
                }
            } catch (IOException e) {
                log.warn("Failed to scan classes in {}: {}", classesDir, e.getMessage());
            }
        }

        if (candidates.isEmpty()) {
            log.debug("No main class detected - falling back to server-only restart");
            return null;
        }
        if (candidates.size() > 1) {
            Collections.sort(candidates);
            log.warn("Multiple main classes detected: {} - using {}", candidates, candidates.get(0));
        }
        return candidates.get(0);
    }

    private boolean hasMainMethod(Path classFile) {
        try {
            String content = new String(Files.readAllBytes(classFile), java.nio.charset.StandardCharsets.ISO_8859_1);
            return content.contains(MAIN_METHOD_NAME) && content.contains(MAIN_METHOD_DESCRIPTOR);
        } catch (IOException e) {
            log.debug("Could not scan {}: {}", classFile, e.getMessage());
            return false;
        }
    }

    private String className(Path relativeClassPath) {
        return relativeClassPath.toString()
                .replace(File.separatorChar, '.')
                .replaceAll("\\.class$", "");
    }

    /**
     * Restarts the application: creates a fresh child-first classloader over
     * the recompiled classes and re-runs the detected main class. The new
     * application instance starts its own server and its own hot reloader.
     */
    private void restartApplication(String mainClass) throws Exception {
        List<URL> urls = new ArrayList<>();
        for (Path srcMain : srcMainDirs) {
            Path output = moduleRoot(srcMain).resolve("target").resolve("classes");
            if (Files.isDirectory(output)) {
                urls.add(output.toUri().toURL());
            }
        }

        ClassLoader loader = new RestartClassLoader(
                urls.toArray(URL[]::new), HotReloader.class.getClassLoader());

        Class<?> type = loader.loadClass(mainClass);
        Method main = type.getMethod(MAIN_METHOD_NAME, String[].class);
        main.invoke(null, (Object) mainArguments(mainClass));
        log.debug("Application restarted after hot reload: {}", mainClass);
    }

    /**
     * Extracts the original program arguments from {@code sun.java.command}
     * when the application was launched as {@code java -cp ... MainClass args}.
     */
    private String[] mainArguments(String mainClass) {
        String command = System.getProperty("sun.java.command");
        if (command != null && command.startsWith(mainClass)) {
            String rest = command.substring(mainClass.length()).trim();
            if (!rest.isEmpty()) {
                return rest.split("\\s+");
            }
        }
        return new String[0];
    }

    private void stopServerQuietly() {
        try {
            server.stop();
        } catch (Exception e) {
            log.warn("Server stop during reload: {}", e.getMessage());
        }
    }

    /**
     * Returns the module root directory that owns the given {@code src/main} directory.
     */
    private Path moduleRoot(Path srcMain) {
        // <module>/src/main -> <module>
        Path src = srcMain.getParent();
        return src != null && src.getParent() != null ? src.getParent() : srcMain;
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

    /**
     * A child-first classloader used to reload recompiled application classes.
     * Classes found in the given URLs (the recompiled {@code target/classes}
     * directories) win over the parent classloader, so handlers and other
     * application classes are reloaded fresh while framework classes (Netty,
     * Jawisp, ...) are still shared from the parent.
     */
    private static final class RestartClassLoader extends URLClassLoader {

        RestartClassLoader(URL[] urls, ClassLoader parent) {
            super(urls, parent);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded == null) {
                    try {
                        loaded = findClass(name); // child first
                    } catch (ClassNotFoundException e) {
                        loaded = getParent().loadClass(name);
                    }
                }
                if (resolve) {
                    resolveClass(loaded);
                }
                return loaded;
            }
        }
    }
}
