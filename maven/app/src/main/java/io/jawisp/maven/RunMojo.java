package io.jawisp.maven;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.Execute;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.plugins.annotations.ResolutionScope;
import org.apache.maven.project.MavenProject;

/**
 * Runs the Jawisp application of the current Maven project.
 *
 * <p>The goal first executes the {@code compile} lifecycle phase (so sources
 * are compiled if necessary), then detects the main class automatically or
 * uses the configured {@code mainClass}, and finally forks a new JVM with the
 * project runtime classpath.</p>
 *
 * <p>Usage:</p>
 * <pre>
 * mvn -pl examples/quickstart app:run
 * </pre>
 */
@Mojo(name = "run",
        defaultPhase = LifecyclePhase.NONE,
        requiresDependencyResolution = ResolutionScope.RUNTIME_PLUS_SYSTEM,
        threadSafe = true)
@Execute(phase = LifecyclePhase.COMPILE)
public class RunMojo extends AbstractMojo {

    private static final String MAIN_METHOD_DESCRIPTOR = "([Ljava/lang/String;)V";

    /**
     * The main class to run. If not set, it is detected automatically by
     * scanning compiled classes for a {@code public static void main(String[])}
     * method.
     */
    @Parameter(property = "jawisp.mainClass")
    private String mainClass;

    /**
     * Additional program arguments passed to the application.
     */
    @Parameter
    private List<String> arguments;

    /**
     * Extra JVM arguments for the forked process, e.g. {@code -Xmx512m}.
     */
    @Parameter
    private List<String> jvmArguments;

    @Parameter(defaultValue = "${project}", required = true, readonly = true)
    private MavenProject project;

    @Override
    public void execute() throws MojoExecutionException {
        String main = mainClass != null && !mainClass.isBlank() ? mainClass : detectMainClass();
        getLog().info("Running " + main + " ...");

        String classpath = buildClasspath();

        List<String> command = new ArrayList<>();
        command.add(javaExecutable());
        if (jvmArguments != null) {
            command.addAll(jvmArguments);
        }
        command.add("-cp");
        command.add(classpath);
        command.add(main);
        if (arguments != null) {
            command.addAll(arguments);
        }

        Process process = null;
        try {
            process = new ProcessBuilder(command)
                    .directory(project.getBasedir())
                    .inheritIO()
                    .start();

            final Process running = process;
            Thread shutdownHook = new Thread(() -> {
                running.destroy();
                try {
                    running.waitFor();
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }, "jawisp-run-shutdown");
            Runtime.getRuntime().addShutdownHook(shutdownHook);
            try {
                int exitCode = process.waitFor();
                Runtime.getRuntime().removeShutdownHook(shutdownHook);
                if (exitCode != 0) {
                    throw new MojoExecutionException(
                            "Application terminated with exit code " + exitCode);
                }
            } finally {
                try {
                    Runtime.getRuntime().removeShutdownHook(shutdownHook);
                } catch (IllegalStateException ignored) {
                    // JVM is shutting down; hook already removed or running
                }
            }
        } catch (IOException e) {
            throw new MojoExecutionException("Failed to start application: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MojoExecutionException("Application run interrupted", e);
        } finally {
            if (process != null && process.isAlive()) {
                process.destroy();
            }
        }
    }

    /**
     * Builds the classpath: compiled output directory + all resolved runtime
     * artifacts (including transitive dependencies).
     */
    private String buildClasspath() throws MojoExecutionException {
        List<String> entries = new ArrayList<>();

        String outputDirectory = project.getBuild().getOutputDirectory();
        if (outputDirectory == null || !new File(outputDirectory).isDirectory()) {
            throw new MojoExecutionException(
                    "Compiled classes not found in " + outputDirectory
                            + " - run 'mvn compile' first");
        }
        entries.add(outputDirectory);

        if (project.getArtifacts() != null) {
            for (var artifact : project.getArtifacts()) {
                if (artifact.getFile() != null) {
                    entries.add(artifact.getFile().getAbsolutePath());
                }
            }
        }

        return String.join(File.pathSeparator, entries);
    }

    /**
     * Scans {@code target/classes} for a class declaring
     * {@code public static void main(String[])}. The check is done by scanning
     * class file bytes for the method name/descriptor constants, so no classes
     * are loaded (no static initializer side effects).
     */
    private String detectMainClass() throws MojoExecutionException {
        Path classesDir = new File(project.getBuild().getOutputDirectory()).toPath();
        if (!Files.isDirectory(classesDir)) {
            throw new MojoExecutionException("Directory " + classesDir + " does not exist");
        }

        List<String> candidates = new ArrayList<>();
        try (Stream<Path> paths = Files.walk(classesDir)) {
            for (Path path : (Iterable<Path>) paths
                    .filter(p -> p.toString().endsWith(".class"))::iterator) {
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
            throw new MojoExecutionException("Failed to scan classes: " + e.getMessage(), e);
        }

        if (candidates.isEmpty()) {
            throw new MojoExecutionException(
                    "No main class found. Configure <mainClass> in the plugin configuration "
                            + "or set -Djawisp.mainClass=...");
        }
        if (candidates.size() > 1) {
            Collections.sort(candidates);
            throw new MojoExecutionException(
                    "Multiple main classes found: " + candidates
                            + ". Configure <mainClass> in the plugin configuration.");
        }
        return candidates.get(0);
    }

    private boolean hasMainMethod(Path classFile) {
        try {
            String content = new String(Files.readAllBytes(classFile), StandardCharsets.ISO_8859_1);
            return content.contains("main") && content.contains(MAIN_METHOD_DESCRIPTOR);
        } catch (IOException e) {
            getLog().debug("Could not scan " + classFile + ": " + e.getMessage());
            return false;
        }
    }

    private String className(Path relativeClassPath) {
        String name = relativeClassPath.toString()
                .replace(File.separatorChar, '.')
                .replaceAll("\\.class$", "");
        return name.intern();
    }

    private String javaExecutable() {
        String separator = File.separator;
        return System.getProperty("java.home") + separator + "bin" + separator + "java";
    }
}