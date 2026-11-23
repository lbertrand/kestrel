![Kestrel Logo Concept 1](docs/assets/kestrel-logo-concept-1.png)
![Kestrel Logo Concept 2](docs/assets/kestrel-logo-concept-2.png)
![Kestrel Logo Concept 4](docs/assets/kestrel-logo-concept-4.png)

# Kestrel Framework

[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](https://opensource.org/licenses/MIT)
[![Java Version](https://img.shields.io/badge/Java-25-orange.svg)](https://www.oracle.com/java/technologies/javase/jdk25-relnotes.html)
[![Coverage](https://img.shields.io/badge/Coverage-90%25%2B-brightgreen.svg)](#building-from-source)

**Kestrel** is an opinionated Java framework for building high-performance, cloud-native backend applications. It's designed to provide the massive scalability of non-blocking I/O with the developer experience of simple, synchronous, blocking code.

The core philosophy is **"Write Blocking, Run Async."**

* **Status:** In Development
* **Version:** 1.0.0-SNAPSHOT

## Design Pillars

1.  **Virtual Threads First**: Designed from the ground up for Java 25's project Loom. Every request is a lightweight task managed by a virtual-thread-native web server (Helidon Nima).
2.  **No Magic, No Reflection**: Both programmatic (`MediaCodec<T>` / `JsonCodec<T>`) and AOT (`kestrel-aot-core`) modes operate with zero runtime reflection and zero lookup magic, ensuring rapid startup and minimal memory allocation.
3.  **Modern Java (Java 25)**: Fully embraces records, virtual threads (Project Loom), and structured concurrency.

## Project Structure

Kestrel is built with a strict symmetrical modularity standard:

*   **`kestrel-core`**: The programmatic engine with zero-reflection `MediaCodec<T>` SPI, RFC 9457 `ProblemDetail` / `ProblemDetailMapper`, global & group-scoped `ExceptionMapper` / `ExceptionHandler`, return-style `Response<T>` / `ResultHandler<T>`, `Kestrel.run()` bootstrap SPI, and typesafe `Config` / `ConfigReader<T>` / profile-aware `DefaultConfig`.
*   **`kestrel-aot-core-api`**: Core AOT annotations (`@Kestrel`, `@Path`, `@Get`, `@Post`, `@ExceptionHandler`, `@ConfigPrefix`, `@DefaultValue`, `@Value`, etc.) and extension SPI.
*   **`kestrel-aot-core`**: The central AOT orchestrator generating direct `*_RouteProvider` (with controller-scoped `@ExceptionHandler` dispatch), `<Record>_ConfigReader` with startup config injection, Java 25 `switch` `KestrelGeneratedExceptionMapper`, and direct `<App>_AotApplication implements KestrelApplication` bootstraps.
*   **`kestrel-aot-media-json-api`**: Generic JSON metadata annotations (`@io.kestrel.json.Json`).
*   **`kestrel-aot-media-json`**: Compile-time AOT processor bridging `@Json` DTOs and routes/exception handlers to Avaje JsonB adapters and `MediaCodec<T>` code generation.
*   **`kestrel-media-json`**: Zero-reflection JSON codec (`JsonCodec<T>` / `JsonTypes`) backed by Avaje JsonB `3.16`, shared by both Programmatic and AOT modes.
*   **`kestrel-features-static-files`** / **`kestrel-aot-features-static-files(-api)`**: Composable programmatic and declarative (`@StaticFiles`) classpath asset serving.
*   **`kestrel-features-config`** / **`kestrel-aot-features-config(-api)`**: Library-agnostic external, YAML, Kubernetes ConfigMap/Secret, and live-reloading configuration (`DynamicConfig` / `DynamicConfigBuilder` and repeatable `@ConfigSource` direct AOT wiring).
*   **`kestrel-features-cors`** / **`kestrel-aot-features-cors(-api)`**: Immutable, library-agnostic programmatic (`Cors`) and declarative (`@Cors`) Cross-Origin Resource Sharing support.
*   **`kestrel-testing` / `kestrel-aot-testing`**: Zero-reflection integration testing primitives (`@KestrelTest`, `@KestrelAotTest`, and `KestrelClient` with `expectProblemDetail(...)`).

* **Examples & Performance**
    *   **`kestrel-example`**: Demonstrates usage of the core programmatic API.
    *   **`kestrel-aot-example`**: Demonstrates the annotation-driven, reflection-free programming model.
    * **`kestrel-performance-tests`**: Gatling-based suite for benchmarking virtual thread efficiency.

## Building from Source

Kestrel uses Apache Maven and requires Java 25 LTS.

```shell
./mvnw clean verify
```

## Programmatic API Example

For developers who prefer explicit control without annotation processing boilerplate, Kestrel provides a fluent, zero-reflection programmatic API.

```java
import io.kestrel.Kestrel;
import io.kestrel.Response;
import io.kestrel.json.Json;
import io.kestrel.media.json.JsonCodec;
import io.kestrel.staticfiles.StaticFiles;

public class MyApp {
    private static final JsonCodec<MyRecord> MY_RECORD_CODEC = JsonCodec.of(MyRecord.class);
    private static final JsonCodec<ErrorResponse> ERROR_CODEC = JsonCodec.of(ErrorResponse.class);

    @Json
    public record MyRecord(String val) {}

    @Json
    public record ErrorResponse(String message) {}

    public static void main(String[] args) {
        Kestrel.create()
            .port(8080)
            .feature(StaticFiles.fromClasspath("static").at("/"))
            .exception(
                IllegalArgumentException.class,
                (ex, req, res) -> res.badRequest(new ErrorResponse(ex.getMessage()), ERROR_CODEC))
            .routes(r -> {
                r.get("/hello", (req, res) -> res.ok("World"));
                // Explicit-codec return handler (200 JSON or 404 when null)
                r.get("/item/{val}", MY_RECORD_CODEC, req -> new MyRecord(req.pathParam("val").orElse("default")));
                // Return-style Response<T> handler with custom status & headers
                r.post("/data", req -> {
                    var input = req.body(MY_RECORD_CODEC);
                    return Response.status(202)
                        .header("X-Processed", "true")
                        .body(new MyRecord(input.val() + " processed"), MY_RECORD_CODEC);
                });
            })
            .build()
            .start();
    }
}
```

## AOT Controller Example

Kestrel also supports an annotation-driven model where static features, routing, Java 25 pattern-matching `@ExceptionHandler` mappers, and `MediaCodec<T>` serialization wiring are generated at compile time, emitting the exact same zero-reflection programmatic code:

```java
import static io.kestrel.Kestrel.run;

import io.kestrel.Response;
import io.kestrel.aot.annotations.*;
import io.kestrel.aot.staticfiles.StaticFiles;
import io.kestrel.json.Json;

@Kestrel
@StaticFiles(location = "static", context = "/")
public class MyApp {
    public static void main(String[] args) {
        run(args); // Loads generated MyApp_AotApplication directly
    }
}

@Path("/api")
public class MyRoutes {

    @Get("/greet/{name}")
    public String greet(@PathParam("name") String name) {
        return "Hello, " + name + "!";
    }

    @Post("/data")
    @Json
    public Response<MyRecord> process(@Body MyRecord input) {
        return Response.status(202)
            .header("X-Processed", "true")
            .body(new MyRecord(input.val() + " processed"));
    }
}

public class GlobalErrors {

    @ExceptionHandler(status = 400)
    @Json
    public ErrorResponse onBadRequest(IllegalArgumentException ex) {
        return new ErrorResponse(ex.getMessage());
    }
}

public record MyRecord(String val) {}
public record ErrorResponse(String message) {}
```

Integration tests can use `@KestrelAotTest` (`@KestrelTest(provider = AotAppProvider.class)`) to boot the generated `KestrelApplication` directly:

```java
@KestrelAotTest
class MyAppTest {
    @Test
    void greetWorks(KestrelClient client) {
        client.get("/api/greet/Kestrel").exchange().expectStatus(200).expectBody().isEqualTo("Hello, Kestrel!");
    }
}
```

## Typesafe Configuration

Kestrel binds typed configuration records with zero runtime reflection across both modes (`System properties -> Env vars -> application-{profile}.properties -> application.properties`):

```java
// Programmatic: explicit ConfigReader<T> bound once at startup via routes(ConfigRouteProvider)
public record DbConfig(String url, int poolSize) {
    static DbConfig read(Config config, String prefix) {
        var db = config.prefixed(prefix);
        return new DbConfig(db.getString("url").orElseThrow(), db.getInt("pool-size").orElse(16));
    }
}

Kestrel.create()
    .routes((r, config) -> {
        DbConfig db = config.read("app.db", DbConfig::read);
        r.get("/db", (req, res) -> res.ok(db, DB_CODEC));
    })
    .start();
```

```java
// AOT: @ConfigPrefix generates DbConfig_ConfigReader and binds once in constructor at startup
@ConfigPrefix("app.db")
public record DbConfig(String url, @DefaultValue("16") int poolSize) {}

@Path("/db")
public class DbRoutes {
    private final DbConfig db;

    public DbRoutes(DbConfig db) {
        this.db = db;
    }

    @Get
    @Json
    public DbConfig info() {
        return db;
    }
}
```

For live-reloading external files or YAML without restarts, add `kestrel-features-config` (`DynamicConfig.builder().file(...).pollEvery(...)`) and inject `ConfigRef<DbConfig>` in constructors (or `config.watch("app.db", DbConfig::read)` programmatically) so `dbRef.get()` updates atomically off the request thread:

```java
// Dynamic AOT / Programmatic live reload — hot path is a single AtomicReference.get()
@Kestrel
@ConfigSource(file = "/etc/app/config.yaml", optional = true, pollInterval = "2s")
@ConfigSource(classpath = "application.yaml", optional = true)
public class MyApp {
    public static void main(String[] args) {
        run(args); // Direct DynamicConfig.builder() wiring without ServiceLoader
    }
}

// Inject ConfigRef<DbConfig> in constructors (or startupConfig.watch("app.db", DbConfig::read))
```

## IDE Setup (IntelliJ IDEA)

To ensure your IDE is aligned with the project's code style and quality standards, follow these setup steps:

### Code Formatting (Google Java Format)

1.  Install the **"google-java-format"** plugin from the marketplace.
2.  In `Settings/Preferences` -> `Other Settings` -> `google-java-format`, check the **"Enable"** box.

### Static Analysis (Checkstyle)

The project uses a custom Checkstyle configuration (`kestrel_checkstyle.xml`) based on Google Java Style with additional design guardrails.

1.  Install the **"Checkstyle-IDEA"** plugin.
2.  Go to `Settings/Preferences` -> `Tools` -> `Checkstyle`.
3.  Set the **Checkstyle version** to **13.0.0** to match the project configuration.
4.  In the "Configuration File" panel, add a new configuration:
    *   **Description**: Kestrel Checkstyle
    *   **File**: Select `kestrel_checkstyle.xml` from the project root.
5.  Ensure the new configuration is active for the project.

## Future Plans

* **Project Documentation Website:** Set up GitHub Pages using MkDocs for comprehensive project documentation.
* **Module Implementation:** Continue to implement the essential, ecosystem, and advanced modules as outlined in the [design document](docs/design.md).
* **Performance Testing:** Enhance the `kestrel-performance-tests` suite to provide deep analysis of virtual thread pinning events.
