# Jawisp Quick Start Example

The simplest way to get started with Jawisp framework.

## What This Example Shows

- Basic server setup with `Jawisp.build()`
- Route configuration with path parameters
- HTML template rendering with Pebble
- REST API endpoints returning JSON
- Request body parsing
- Error handling
- Development hot-reload with the optional `jawisp-devtools` plugin module

## Running

```bash
# From project root
mvn -pl examples/quickstart test-compile exec:java

# Or from this directory
mvn test-compile exec:java
```

The server will start on http://localhost:8081/

## Endpoints

- `GET /` - Home page with template rendering
- `GET /api/v1/users/:id` - Get user by ID (JSON)
- `POST /api/v1/users` - Create user (JSON)

## Try It

```bash
# Get home page
curl http://localhost:8081/

# Get user
curl http://localhost:8081/api/v1/users/123

# Create user
curl -X POST http://localhost:8081/api/v1/users \
  -H "Content-Type: application/json" \
  -d '{"id": 1, "name": "Alice", "age": 30}'
```

## Key Code

```java
public static void main(String[] args) {
    Jawisp.build(config -> config
            .propertyFile("test.properties")
            .routes(route -> route
                    .get("/", Application::homePage)
                    .path("/api/v1/users", api -> api
                            .get(":id", Application::getUser)
                            .post("/", Application::createUser)))
                    .error(404, ctx -> ctx.text("Generic 404 Error"))))
            .start();
}
```

## Hot Reload

Hot reload lives in the separate `jawisp-devtools` module, so it is fully
opt-in for consumers. Just add the dependency — no application code needed:

```xml
<dependency>
    <groupId>io.jawisp</groupId>
    <artifactId>jawisp-devtools</artifactId>
    <version>${project.version}</version>
</dependency>
```

When the module is on the classpath and hot reload is enabled in your
properties file, `Jawisp.start()` automatically launches the hot reloader in
the background:

```properties
jawisp.devtools.hotreload.enabled=true
```

The property defaults to `false`. The reloader watches `src/main` and
`src/test` source directories. When a `.java` file changes it:

1. recompiles all `src/main/java` sources into `target/classes`,
2. stops the running server and the current watcher,
3. re-runs the application's `main` method in a fresh classloader with the
   recompiled classes — so the new code (including handlers) takes effect.

If compilation fails, the previously running code keeps serving and the error
is logged instead. Running the app on a JDK (not a JRE) is required, since the
reloader compiles sources in-process.

## Next Steps

- Check out other examples for more advanced features
- Read the core framework documentation
- Explore the API documentation
