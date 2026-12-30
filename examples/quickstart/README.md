# Jawisp Quick Start Example

The simplest way to get started with Jawisp framework.

## What This Example Shows

- Basic server setup with `Jawisp.build()`
- Route configuration with path parameters
- HTML template rendering with Pebble
- REST API endpoints returning JSON
- Request body parsing
- Error handling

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

## Next Steps

- Check out other examples for more advanced features
- Read the core framework documentation
- Explore the API documentation
