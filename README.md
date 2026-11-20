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

*   **`kestrel-core`**: The programmatic engine with zero-reflection `MediaCodec<T>` SPI and built-in typesafe configuration.
*   **`kestrel-aot-core-api`**: Core AOT annotations like `@Path`, `@Get`, and `@Post`.
*   **`kestrel-aot-core`**: The central AOT orchestrator logic.
*   **`kestrel-aot-media-json-api`**: Generic JSON metadata annotations (`@io.kestrel.json.Json`).
*   **`kestrel-aot-media-json`**: Compile-time AOT processor bridging `@Json` DTOs and routes to Avaje JsonB adapters and `MediaCodec<T>` route generation.
*   **`kestrel-media-json`**: Zero-reflection JSON codec (`JsonCodec<T>` / `JsonTypes`) backed by Avaje JsonB `3.16`, shared by both Programmatic and AOT modes.
*   **`kestrel-features-static-files`**: High-performance programmatic asset serving.
*   **`kestrel-testing` / `kestrel-aot-testing`**: Zero-reflection integration testing primitives.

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
import io.kestrel.json.Json;
import io.kestrel.media.json.JsonCodec;

public class MyApp {
    private static final JsonCodec<MyRecord> MY_RECORD_CODEC = JsonCodec.of(MyRecord.class);

    @Json
    public record MyRecord(String val) {}

    public static void main(String[] args) {
        Kestrel.create()
            .port(8080)
            .routes(r -> {
                r.get("/hello", (req, res) -> res.ok("World"));
                r.post("/data", (req, res) -> {
                    var input = req.body(MY_RECORD_CODEC);
                    res.ok(new MyRecord(input.val() + " processed"), MY_RECORD_CODEC);
                });
            })
            .build()
            .start();
    }
}
```

## AOT Controller Example

Kestrel also supports an annotation-driven model where routing and `MediaCodec<T>` serialization wiring are generated at compile time, emitting the exact same zero-reflection programmatic code.

```java
@Path("/api")
public class MyRoutes {

    @Get("/greet/{name}")
    public String greet(@PathParam("name") String name) {
        return "Hello, " + name + "!";
    }

    @Post("/data")
    @Json
    public MyRecord process(@Body MyRecord input) {
        return new MyRecord(input.val() + " processed");
    }
}

@Json
public record MyRecord(String val) {}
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
