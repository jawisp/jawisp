package io.jawisp.devtools;

import java.nio.file.Path;

/**
 * Small helpers for navigating the multi-module project layout
 * ({@code <module>/src/main/java}, {@code <module>/target/classes}, ...).
 */
final class Modules {

    private Modules() {
        // utility class
    }

    /**
     * Returns the module root directory that owns the given {@code src/main}
     * directory.
     */
    static Path moduleRoot(Path srcMain) {
        // <module>/src/main -> <module>
        Path src = srcMain.getParent();
        return src != null && src.getParent() != null ? src.getParent() : srcMain;
    }

    /**
     * Returns the compiled output directory ({@code <module>/target/classes})
     * of the module that owns the given {@code src/main} directory.
     */
    static Path classesDir(Path srcMain) {
        return moduleRoot(srcMain).resolve("target").resolve("classes");
    }
}
