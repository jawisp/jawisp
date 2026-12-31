package io.jawisp.devtools;

import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Re-runs the application's main class in a fresh child-first classloader
 * over the recompiled classes. The new application instance starts its own
 * server and its own hot reloader.
 */
final class ApplicationRelauncher {

    private static final Logger log = LoggerFactory.getLogger(ApplicationRelauncher.class);

    private static final String MAIN_METHOD_NAME = "main";

    /**
     * Relaunches the given main class over the recompiled output directories.
     *
     * <p>The classloader is intentionally not closed: the restarted
     * application keeps running on its own threads and may lazily load more
     * classes (reflection, service loading, ...) through it, so closing the
     * loader after {@code main} returns would break the running application.
     * Each restart creates a fresh loader and the previous ones become
     * garbage once the application instance they host is replaced.
     */
    void relaunch(String mainClass, List<Path> srcMainDirs) throws Exception {
        List<URL> urls = new ArrayList<>();
        for (Path srcMain : srcMainDirs) {
            Path output = Modules.classesDir(srcMain);
            if (Files.isDirectory(output)) {
                urls.add(output.toUri().toURL());
            }
        }

        @SuppressWarnings("resource") // loader must stay open for the restarted application's lifetime
        ClassLoader loader = new RestartClassLoader(
                urls.toArray(URL[]::new), ApplicationRelauncher.class.getClassLoader());

        Class<?> type = loader.loadClass(mainClass);
        Method main = type.getMethod(MAIN_METHOD_NAME, String[].class);

        // The restarted application (and any threads it spawns, e.g. its own
        // hot reloader) must see the recompiled classes through the restart
        // classloader, including via the thread context classloader used by
        // ServiceLoader. Otherwise service providers get loaded by the parent
        // classloader while the service types come from the child loader,
        // which fails with "not a subtype" errors.
        Thread current = Thread.currentThread();
        ClassLoader originalTccl = current.getContextClassLoader();
        try {
            current.setContextClassLoader(loader);
            main.invoke(null, (Object) mainArguments(mainClass));
        } finally {
            current.setContextClassLoader(originalTccl);
        }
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

    /**
     * A child-first classloader used to reload recompiled classes. Classes
     * found in the given URLs (the recompiled {@code target/classes}
     * directories of all project modules, including jawisp core) win over
     * the parent classloader, so changes in any project module take effect
     * after a reload. Third-party libraries (Netty, Jackson, ...) are still
     * shared from the parent.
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
