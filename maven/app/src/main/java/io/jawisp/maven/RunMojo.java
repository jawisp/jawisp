package io.jawisp.maven;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
 * <p>Workspace awareness: when the application belongs to a multi-module
 * project, dependencies that are sibling modules of the same reactor are
 * taken from their {@code target/classes} directories instead of the
 * (possibly stale) jars in the local repository. Sibling modules whose
 * sources are newer than their compiled output are recompiled automatically
 * before the application starts, so local changes to e.g. the framework
 * modules are always reflected without installing them first.</p>
 *
 * <p>Modules without a main class (libraries, aggregators) are skipped, so
 * the goal can safely be applied to a whole reactor.</p>
 *
 * <p>Usage:</p>
 * <pre>
 * mvn -pl examples/quickstart -am app:run
 * </pre>
 */
@Mojo(name = "run",
        defaultPhase = LifecyclePhase.NONE,
        requiresDependencyResolution = ResolutionScope.RUNTIME_PLUS_SYSTEM,
        threadSafe = true)
@Execute(phase = LifecyclePhase.COMPILE)
public class RunMojo extends AbstractMojo {

    private static final String MAIN_METHOD_NAME = "main";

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

    @Parameter(defaultValue = "${maven.home}", readonly = true)
    private String mavenHome;

    @Override
    public void execute() throws MojoExecutionException {
        String main = mainClass != null && !mainClass.isBlank() ? mainClass : detectMainClass();
        if (main == null) {
            // Library or aggregator module without an entry point - skip so
            // that 'mvn -pl <app> -am app:run' works on the whole reactor.
            getLog().debug("No main class found in " + project.getArtifactId() + " - skipping");
            return;
        }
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
     * artifacts (including transitive dependencies). Artifacts that belong to
     * a sibling module of the current multi-module project are replaced by
     * that module's {@code target/classes} directory when it exists, so local
     * changes are used without installing them into the local repository.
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

        Map<String, File> workspaceOutputs = findWorkspaceOutputs();

        recompileStaleWorkspaceModules(workspaceOutputs);

        if (project.getArtifacts() != null) {
            for (var artifact : project.getArtifacts()) {
                File workspaceOutput = workspaceOutputs.get(artifact.getArtifactId());
                if (workspaceOutput != null) {
                    entries.add(workspaceOutput.getAbsolutePath());
                    getLog().debug("Using workspace classes for " + artifact.getArtifactId()
                            + " instead of " + artifact.getFile());
                } else if (artifact.getFile() != null) {
                    entries.add(artifact.getFile().getAbsolutePath());
                }
            }
        }

        return String.join(File.pathSeparator, entries);
    }

    /**
     * Recompiles workspace (sibling) modules whose sources are newer than
     * their compiled output, so that the application always runs against
     * the current source code instead of stale {@code target/classes}.
     *
     * @param workspaceOutputs artifactId -&gt; {@code target/classes} map
     * @throws MojoExecutionException if recompilation fails
     */
    private void recompileStaleWorkspaceModules(Map<String, File> workspaceOutputs) throws MojoExecutionException {
        Path root = findProjectRoot(project.getBasedir().toPath());
        if (root == null) {
            return;
        }
        List<String> stale = new ArrayList<>();
        for (var entry : workspaceOutputs.entrySet()) {
            Path moduleDir = entry.getValue().getParentFile().getParentFile().toPath();
            if (isStale(moduleDir)) {
                stale.add(entry.getKey());
            }
        }
        if (stale.isEmpty()) {
            return;
        }
        getLog().info("Workspace module(s) out of date, recompiling: " + String.join(", ", stale));

        List<String> command = new ArrayList<>();
        command.add(mavenExecutable());
        command.add("-q");
        command.add("compile");
        for (String artifactId : stale) {
            command.add("-pl");
            command.add(":" + artifactId);
        }
        command.add("-am");
        try {
            Process process = new ProcessBuilder(command)
                    .directory(root.toFile())
                    .inheritIO()
                    .start();
            int exitCode = process.waitFor();
            if (exitCode != 0) {
                throw new MojoExecutionException(
                        "Recompiling stale workspace module(s) failed with exit code " + exitCode);
            }
        } catch (IOException e) {
            throw new MojoExecutionException("Failed to recompile workspace module(s): " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MojoExecutionException("Recompilation interrupted", e);
        }
    }

    /**
     * Checks whether any file below {@code src/main} of the module is newer
     * than the newest file in its {@code target/classes} output directory.
     *
     * @param moduleDir the module directory
     * @return true if the module output is missing or older than its sources
     */
    private boolean isStale(Path moduleDir) {
        Path src = moduleDir.resolve("src").resolve("main");
        if (!Files.isDirectory(src)) {
            return false;
        }
        long newestClass = newestMtime(moduleDir.resolve("target").resolve("classes"));
        try (Stream<Path> paths = Files.walk(src)) {
            return paths.filter(Files::isRegularFile)
                    .anyMatch(p -> lastModified(p) > newestClass);
        } catch (IOException e) {
            getLog().debug("Staleness check failed for " + moduleDir + ": " + e.getMessage());
            return false;
        }
    }

    /**
     * Returns the newest last-modified timestamp below the given directory,
     * or 0 if the directory does not exist or cannot be read.
     */
    private long newestMtime(Path dir) {
        if (!Files.isDirectory(dir)) {
            return 0;
        }
        try (Stream<Path> paths = Files.walk(dir)) {
            return paths.filter(Files::isRegularFile)
                    .mapToLong(RunMojo::lastModified)
                    .max()
                    .orElse(0);
        } catch (IOException e) {
            return 0;
        }
    }

    private static long lastModified(Path path) {
        try {
            return Files.getLastModifiedTime(path).toMillis();
        } catch (IOException e) {
            return 0;
        }
    }

    /**
     * Maps artifactId -&gt; {@code target/classes} of every module of the
     * multi-module project the current module belongs to. Only modules whose
     * output directory already exists are included; others fall back to the
     * resolved artifacts (jars from the local repository).
     */
    private Map<String, File> findWorkspaceOutputs() {
        Map<String, File> outputs = new HashMap<>();
        Path root = findProjectRoot(project.getBasedir().toPath());
        if (root == null) {
            return outputs;
        }
        try (Stream<Path> poms = Files.walk(root)) {
            for (Path pom : (Iterable<Path>) poms
                    .filter(p -> p.getFileName().toString().equals("pom.xml"))::iterator) {
                Path moduleDir = pom.getParent();
                if (isExcludedDir(moduleDir)) {
                    continue;
                }
                String artifactId = readArtifactId(pom);
                if (artifactId == null) {
                    continue;
                }
                File classes = moduleDir.resolve("target/classes").toFile();
                if (classes.isDirectory()) {
                    outputs.put(artifactId, classes);
                }
            }
        } catch (IOException e) {
            getLog().debug("Workspace scan failed: " + e.getMessage());
        }
        return outputs;
    }

    /**
     * Walks up from the given directory to the topmost ancestor that contains
     * a {@code pom.xml}, i.e. the aggregator root of the multi-module project.
     */
    private Path findProjectRoot(Path start) {
        Path current = start;
        Path parent = current.getParent();
        while (parent != null && Files.isRegularFile(parent.resolve("pom.xml"))) {
            current = parent;
            parent = current.getParent();
        }
        return current;
    }

    private boolean isExcludedDir(Path dir) {
        for (Path part : dir) {
            String name = part.toString();
            if (name.equals("target") || name.equals("build") || name.equals(".git")
                    || name.equals("node_modules")) {
                return true;
            }
        }
        return false;
    }

    private String readArtifactId(Path pom) {
        try {
            String content = Files.readString(pom);
            // artifactId declared directly in this pom (not the parent one):
            // take the first occurrence that is not inside a <parent> block.
            java.util.regex.Matcher matcher = java.util.regex.Pattern
                    .compile("<artifactId>([^<]+)</artifactId>")
                    .matcher(content);
            int parentStart = content.indexOf("<parent>");
            int parentEnd = parentStart >= 0 ? content.indexOf("</parent>") : -1;
            while (matcher.find()) {
                int pos = matcher.start();
                if (parentStart >= 0 && pos > parentStart && pos < parentEnd) {
                    continue; // the parent's artifactId, not this module's own
                }
                return matcher.group(1);
            }
            return null;
        } catch (IOException e) {
            getLog().debug("Could not read " + pom + ": " + e.getMessage());
            return null;
        }
    }

    /**
     * Scans {@code target/classes} for a class declaring
     * {@code public static void main(String[])}. Classes are linked without
     * initialization (no static initializers run) and the method is verified
     * via reflection, so classes that merely mention {@code "main"} in a
     * string constant are not mistaken for entry points.
     *
     * @return the main class name, or {@code null} if this module has no
     *         compiled output or contains no entry point
     */
    private String detectMainClass() throws MojoExecutionException {
        Path classesDir = new File(project.getBuild().getOutputDirectory()).toPath();
        if (!Files.isDirectory(classesDir)) {
            return null;
        }

        List<String> candidates = new ArrayList<>();
        try (java.net.URLClassLoader loader = new java.net.URLClassLoader(
                new java.net.URL[] { classesDir.toUri().toURL() },
                getClass().getClassLoader())) {
            try (Stream<Path> paths = Files.walk(classesDir)) {
                for (Path path : (Iterable<Path>) paths
                        .filter(p -> p.toString().endsWith(".class"))::iterator) {
                    String className = className(classesDir.relativize(path));
                    if (className.contains("$") || className.endsWith("module-info")
                            || className.endsWith("package-info")) {
                        continue;
                    }
                    if (hasMainMethod(className, loader)) {
                        candidates.add(className);
                    }
                }
            }
        } catch (IOException e) {
            throw new MojoExecutionException("Failed to scan classes: " + e.getMessage(), e);
        }

        if (candidates.isEmpty()) {
            return null;
        }
        if (candidates.size() > 1) {
            Collections.sort(candidates);
            throw new MojoExecutionException(
                    "Multiple main classes found: " + candidates
                            + ". Configure <mainClass> in the plugin configuration.");
        }
        return candidates.get(0);
    }

    private boolean hasMainMethod(String className, ClassLoader loader) {
        try {
            // initialize = false: link only, no static initializers run
            Class<?> clazz = Class.forName(className, false, loader);
            Method main = clazz.getMethod(MAIN_METHOD_NAME, String[].class);
            return java.lang.reflect.Modifier.isPublic(main.getModifiers())
                    && java.lang.reflect.Modifier.isStatic(main.getModifiers());
        } catch (ClassNotFoundException | NoSuchMethodException e) {
            return false;
        } catch (LinkageError | RuntimeException e) {
            getLog().debug("Skipping " + className + " while scanning for main method: " + e);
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

    /**
     * Resolves the Maven executable: prefers {@code ${maven.home}/bin/mvn}
     * (or {@code mvn.cmd} on Windows) and falls back to {@code mvn} on PATH.
     */
    private String mavenExecutable() {
        String script = System.getProperty("os.name", "").toLowerCase().contains("windows")
                ? "mvn.cmd" : "mvn";
        if (mavenHome != null && !mavenHome.isBlank()) {
            File candidate = new File(mavenHome, "bin" + File.separator + script);
            if (candidate.isFile()) {
                return candidate.getAbsolutePath();
            }
        }
        return script;
    }
}