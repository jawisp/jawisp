package io.jawisp.devtools;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Recompiles project sources with the system Java compiler (if available)
 * into the corresponding {@code target/classes} directories.
 */
final class SourceCompiler {

    private static final Logger log = LoggerFactory.getLogger(SourceCompiler.class);

    /**
     * Recompiles all sources under every discovered {@code src/main} directory.
     *
     * @param srcMainDirs the {@code <module>/src/main} directories to compile
     * @return true if compilation succeeded (or no compiler is needed)
     */
    boolean recompile(List<Path> srcMainDirs) {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            log.warn("No system Java compiler available (JRE?) - restarting without recompilation");
            return true;
        }

        String classpath = buildClasspath(srcMainDirs);
        boolean ok = true;

        for (Path srcMain : srcMainDirs) {
            List<File> sources = collectSources(srcMain);
            if (sources.isEmpty()) {
                continue;
            }
            Path output = Modules.classesDir(srcMain);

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
    private String buildClasspath(List<Path> srcMainDirs) {
        Set<String> entries = new LinkedHashSet<>();

        String jvmClasspath = System.getProperty("java.class.path");
        if (jvmClasspath != null) {
            for (String entry : jvmClasspath.split(File.pathSeparator)) {
                if (!entry.isBlank()) {
                    entries.add(new File(entry).getAbsolutePath());
                }
            }
        }

        for (ClassLoader cl = SourceCompiler.class.getClassLoader(); cl != null; cl = cl.getParent()) {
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
            entries.add(Modules.classesDir(srcMain).toAbsolutePath().toString());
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
}
