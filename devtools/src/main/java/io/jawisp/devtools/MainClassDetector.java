package io.jawisp.devtools;

import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Detects the application's main class by scanning compiled output
 * directories for a {@code public static void main(String[])} method. The
 * classes are linked without initialization (no static initializers run)
 * and the method is verified via reflection, so classes that merely mention
 * {@code "main"} in a string constant are not mistaken for entry points.
 */
final class MainClassDetector {

    private static final Logger log = LoggerFactory.getLogger(MainClassDetector.class);

    private static final String MAIN_METHOD_NAME = "main";

    /**
     * @param srcMainDirs the {@code <module>/src/main} directories whose
     *                    {@code target/classes} output is scanned
     * @return the detected main class name, or {@code null} if none found
     */
    String detect(List<Path> srcMainDirs) {
        List<URL> urls = new ArrayList<>();
        for (Path srcMain : srcMainDirs) {
            Path classesDir = Modules.classesDir(srcMain);
            if (!Files.isDirectory(classesDir)) {
                continue;
            }
            try {
                urls.add(classesDir.toUri().toURL());
            } catch (IOException e) {
                log.warn("Cannot add {} to classpath: {}", classesDir, e.getMessage());
            }
        }
        if (urls.isEmpty()) {
            log.debug("No compiled classes to scan - no main class detected");
            return null;
        }

        List<String> candidates = new ArrayList<>();
        // System classloader as parent: java.base etc. resolve while project
        // classes load from the scanned target/classes directories.
        try (URLClassLoader loader = new URLClassLoader(urls.toArray(URL[]::new),
                MainClassDetector.class.getClassLoader())) {
            for (URL url : urls) {
                Path root = Path.of(url.getPath());
                try (Stream<Path> paths = Files.walk(root)) {
                    paths.forEach(path -> {
                        if (!path.toString().endsWith(".class")) {
                            return;
                        }
                        String className = className(root.relativize(path));
                        if (className.contains("$") || className.endsWith("module-info")
                                || className.endsWith("package-info")) {
                            return;
                        }
                        if (hasMainMethod(className, loader)) {
                            candidates.add(className);
                        }
                    });
                } catch (IOException e) {
                    log.warn("Failed to scan classes in {}: {}", root, e.getMessage());
                }
            }
        } catch (IOException e) {
            log.warn("Failed to close scanning classloader: {}", e.getMessage());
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

    private boolean hasMainMethod(String className, ClassLoader loader) {
        try {
            // initialize = false: link only, no static initializers run
            Class<?> clazz = Class.forName(className, false, loader);
            Method main = clazz.getMethod(MAIN_METHOD_NAME, String[].class);
            return Modifier.isPublic(main.getModifiers())
                    && Modifier.isStatic(main.getModifiers());
        } catch (ClassNotFoundException | NoSuchMethodException e) {
            return false;
        } catch (LinkageError | RuntimeException e) {
            log.debug("Skipping {} while scanning for main method: {}", className, e.toString());
            return false;
        }
    }

    private String className(Path relativeClassPath) {
        return relativeClassPath.toString()
                .replace(java.io.File.separatorChar, '.')
                .replaceAll("\\.class$", "");
    }
}