# Jawisp Examples

This directory contains example projects demonstrating various features and use cases of the Jawisp framework.

## Structure

```
examples/
├── pom.xml                 # Examples parent POM
├── README.md
├── quickstart/            # Quick start example
│   ├── pom.xml
│   └── src/main/
│       ├── java/io/jawisp/examples/quickstart/
│       │   └── Application.java
│       └── resources/
│           ├── test.properties
│           ├── templates/
│           └── static/
└── [future examples]/     # More examples can be added here
```

## Available Examples

### Quick Start (`quickstart/`)
Basic Hello World example showing:
- Setting up a basic server
- Route configuration with path parameters
- Template rendering with Pebble
- REST API endpoints with JSON
- Error handling

**Run:**
```bash
# From project root
mvn -pl examples/quickstart compile exec:java

# Or from examples directory
cd examples/quickstart
mvn compile exec:java
```

**Features:**
- GET `/` - HTML page with template rendering
- GET `/api/v1/users/:id` - JSON user data
- POST `/api/v1/users` - Create user from JSON
- 404 error handling

## Adding New Examples

To add a new example:

1. Create a new module directory:
   ```bash
   mkdir -p examples/my-new-example/src/main/java/io/jawisp/examples/myexample
   mkdir -p examples/my-new-example/src/main/resources
   ```

2. Create `examples/my-new-example/pom.xml`:
   ```xml
   <?xml version="1.0" encoding="UTF-8"?>
   <project>
       <parent>
           <groupId>io.jawisp</groupId>
           <artifactId>jawisp-examples-parent</artifactId>
           <version>1.0.27</version>
       </parent>
       <artifactId>jawisp-examples-my-new-example</artifactId>
       <packaging>jar</packaging>
       
       <dependencies>
           <dependency>
               <groupId>io.jawisp</groupId>
               <artifactId>jawisp</artifactId>
               <version>${project.version}</version>
           </dependency>
           <!-- Add other dependencies as needed -->
       </dependencies>
       
       <build>
           <plugins>
               <plugin>
                   <groupId>org.codehaus.mojo</groupId>
                   <artifactId>exec-maven-plugin</artifactId>
                   <configuration>
                       <mainClass>io.jawisp.examples.myexample.MyExample</mainClass>
                       <classpathScope>test</classpathScope>
                   </configuration>
               </plugin>
           </plugins>
       </build>
   </project>
   ```

3. Update `examples/pom.xml` to add the new module:
   ```xml
   <modules>
       <module>quickstart</module>
       <module>my-new-example</module>
   </modules>
   ```

4. Create your example class with a `main()` method

5. Add resources (templates, static files, properties) as needed

## Example Ideas for Future Modules

- **rest-api/** - Complete REST API with database integration
- **web-app/** - Full web application with sessions and authentication
- **websocket/** - WebSocket example
- **file-upload/** - File upload handling
- **static-server/** - Static file serving example
- **middleware/** - Custom middleware and filters
- **plugins/** - Plugin system demonstration

## Running Examples

Each example can be run independently from the project root:

```bash
mvn -pl examples/quickstart compile exec:java
```

Or navigate to the example directory:

```bash
cd examples/quickstart
mvn compile exec:java
```

## Notes

- Examples are in the **test** source tree since they demonstrate usage patterns
- Each example is self-contained with its own configuration and resources
- All examples use exec-maven-plugin to run the main method
- Template and static resources are example-specific
- Each example can be copied and used as a starting point for new projects