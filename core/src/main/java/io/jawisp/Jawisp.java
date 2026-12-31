package io.jawisp;

import java.lang.reflect.Method;
import java.util.ServiceLoader;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.jawisp.config.Config;
import io.jawisp.config.PropertyReader;
import io.jawisp.http.HttpServer;
import io.jawisp.http.netty.NettyServer;
import io.jawisp.plugin.PluginFactory;

/**
 * The Jawisp class is the main entry point for the JAWISP application.
 * It initializes the HTTP server and manages its lifecycle.
 *
 * @author Taras Chornyi
 * @since 1.0.0
 */
public class Jawisp {
    private static final Logger log = LoggerFactory.getLogger(Jawisp.class);

    private final Config config;
    private final HttpServer server;

    private final AtomicReference<Object> hotReloader = new AtomicReference<>();

    private long startTime = System.nanoTime();

    /**
     * Constructs a new instance of Jawisp with the provided configuration.
     *
     * @param config the configuration for the application
     */
    private Jawisp(Config config) {
        this.config = config;

        log.info("JAWISP v1.0.28 starting ...");

        // Plugin logging - all usable plugin factories registered via ServiceLoader
        var pluginNames = ServiceLoader.load(PluginFactory.class).stream()
                .map(Jawisp::getUsableFactoryName)
                .filter(java.util.Objects::nonNull)
                .distinct()
                .sorted()
                .collect(Collectors.joining(", "));
        if (!pluginNames.isEmpty()) {
            log.info("Plugins: {}", pluginNames);
        }

        // Routes logging
        var index = new java.util.concurrent.atomic.AtomicInteger(1);
        config.getRoutes().forEach(route -> log.info("Route[{}]: {} {}", index.getAndIncrement(),
                route.getMethod().name(), route.getPath()));

        this.server = new NettyServer(config);
    }

    /**
     * Returns the name of the plugin factory if the plugin is usable, i.e.
     * the factory class can be loaded and is able to create a plugin
     * instance (its underlying library is on the classpath). Returns
     * <code>null</code> otherwise.
     *
     * @param provider the ServiceLoader provider of the plugin factory
     * @return the plugin factory name, or null if the plugin is not usable
     */
    @SuppressWarnings("rawtypes")
    private static String getUsableFactoryName(ServiceLoader.Provider<PluginFactory> provider) {
        try {
            PluginFactory<?> factory = provider.get();
            factory.create(); // fails if the plugin library is missing from the classpath
            return factory.getName();
        } catch (Throwable t) {
            log.debug("Plugin '{}' is registered but not usable: {}", provider.type().getName(), t.getMessage());
            return null;
        }
    }

    /**
     * Builds a Jawisp instance with default configuration
     *
     * @return a new Jawisp instance
     */
    public static Jawisp build() {
        return build(config -> {
        });
    }

    /**
     * Builds a Jawisp instance with custom configuration.
     *
     * @param config a consumer to configure the application
     * @return a new Jawisp instance
     */
    public static Jawisp build(Consumer<Config> config) {
        Config cfg = new Config();
        config.accept(cfg);
        return new Jawisp(cfg);
    }

    /**
     * Starts the HTTP server and, when the <code>jawisp-devtools</code>
     * module is on the classpath, the hot-reload watcher as well.
     *
     * @return this Jawisp instance
     */
    public Jawisp start() {
        startServer();
        startHotReload();
        return this;
    }

    /**
     * Starts the HTTP server.
     */
    private void startServer() {
        try {
            server.start();
            long elapsedMs = (System.nanoTime() - startTime) / 1_000_000;
            log.info("Server started on http://localhost:{}/ in {} ms", config.port(), elapsedMs);
        } catch (Exception e) {
            log.error("Server start failed: {}", e.getMessage(), e);
            throw new RuntimeException(e);
        }
    }

    /**
     * Starts the hot reloader if the <code>jawisp-devtools</code> module is
     * present on the classpath and the property
     * <code>jawisp.devtools.hotreload.enabled</code> is set to
     * <code>true</code>. The module is an optional dependency, so it is
     * resolved reflectively and silently skipped when absent.
     */
    private void startHotReload() {
        boolean enabled = PropertyReader.getInstance(config.propertyFile())
                .get(PropertyReader.CONFIG_DEVTOOLS_HOTRELOAD_ENABLED)
                .asBoolean()
                .orElse(false);
        if (!enabled) {
            log.debug("Hot reload disabled (jawisp.devtools.hotreload.enabled is not true)");
            return;
        }
        try {
            Class<?> type = Class.forName("io.jawisp.devtools.HotReloader");
            Object reloader = type.getConstructor(HttpServer.class).newInstance(server);
            Method start = type.getMethod("start");
            start.invoke(reloader);
            if (hotReloader.compareAndSet(null, reloader)) {
                log.info("HotReloader started");
            }
        } catch (ClassNotFoundException e) {
            log.debug("jawisp-devtools not on classpath, hot reload disabled");
        } catch (ReflectiveOperationException e) {
            log.warn("Hot reload failed to start: {}", e.getMessage());
        }
    }

    /**
     * Stops the HTTP server.
     */
    public void stop() {
        Object reloader = hotReloader.get();
        if (reloader != null) {
            try {
                reloader.getClass().getMethod("stop").invoke(reloader);
            } catch (ReflectiveOperationException e) {
                log.warn("HotReloader stop failed: {}", e.getMessage());
            }
        }
        try {
            server.stop();
        } catch (Exception e) {
            log.error("Error during server stop: {}", e.getMessage());
        }
    }

    /**
     * Returns the configuration of the application.
     *
     * @return the configuration
     */
    public Config config() {
        return config;
    }

    /**
     * Returns the HTTP server instance.
     *
     * @return the HTTP server
     */
    public HttpServer server() {
        return server;
    }
}
