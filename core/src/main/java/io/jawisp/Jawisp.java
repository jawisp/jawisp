package io.jawisp;

import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.jawisp.config.Config;
import io.jawisp.config.PropertyReader;
import io.jawisp.http.HttpServer;
import io.jawisp.http.netty.NettyServer;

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

        log.info("JAWISP v1.0.27 starting ...");

        // Template engine logging
        var templateEngine = config.templateEngine();
        if (templateEngine != null) {
            log.info("Plugins: '{}' template rendering engine", templateEngine);
        }

        // Routes logging
        var index = new java.util.concurrent.atomic.AtomicInteger(1);
        config.getRoutes().forEach(route -> log.info("Route[{}]: {} {}", index.getAndIncrement(),
                route.getMethod().name(), route.getPath()));

        this.server = new NettyServer(config);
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
