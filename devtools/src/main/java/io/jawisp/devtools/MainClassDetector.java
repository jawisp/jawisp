package io.jawisp.devtools;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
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
 * check is done on class file bytes, so no classes are loaded.
 */
final class MainClassDetector {

    private static final Logger log = LoggerFactory.getLogger(MainClassDetector.class);

    private static final String MAIN_METHOD_NAME = "main";
    private static final String MAIN_METHOD_DESCRIPTOR = "([Ljava/lang/String;)V";

    /**
     * @param srcMainDirs the {@code <module>/src/main} directories whose
     *                    {@code target/classes} output is scanned
     * @return the detected main class name, or {@code null} if none found
     */
    String detect(List<Path> srcMainDirs) {
        List<String> candidates = new ArrayList<>();
        for (Path srcMain : srcMainDirs) {
            Path classesDir = Modules.classesDir(srcMain);
            if (!Files.isDirectory(classesDir)) {
                continue;
            }
            try (Stream<Path> paths = Files.walk(classesDir)) {
                paths.forEach(path -> {
                    if (!path.toString().endsWith(".class")) {
                        return;
                    }
                    String className = className(classesDir.relativize(path));
                    if (className.contains("$") || className.endsWith("module-info")
                            || className.endsWith("package-info")) {
                        return;
                    }
                    if (hasMainMethod(path)) {
                        candidates.add(className);
                    }
                });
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
            String content = new String(Files.readAllBytes(classFile), StandardCharsets.ISO_8859_1);
            return content.contains(MAIN_METHOD_NAME) && content.contains(MAIN_METHOD_DESCRIPTOR);
        } catch (IOException e) {
            log.debug("Could not scan {}: {}", classFile, e.getMessage());
            return false;
        }
    }

    private String className(Path relativeClassPath) {
        return relativeClassPath.toString()
                .replace(java.io.File.separatorChar, '.')
                .replaceAll("\\.class$", "");
    }
}
