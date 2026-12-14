![Kestrel Logo Concept 1](docs/assets/kestrel-logo-concept-1.png)
![Kestrel Logo Concept 2](docs/assets/kestrel-logo-concept-2.png)
![Kestrel Logo Concept 4](docs/assets/kestrel-logo-concept-4.png)

# Kestrel Framework

[![CI](https://github.com/lbertrand/kestrel/actions/workflows/ci.yml/badge.svg)](https://github.com/lbertrand/kestrel/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](https://opensource.org/licenses/MIT)
[![Java Version](https://img.shields.io/badge/Java-25-orange.svg)](https://www.oracle.com/java/technologies/javase/jdk25-relnotes.html)
[![Coverage](https://img.shields.io/badge/Coverage-90%25%2B-brightgreen.svg)](#quality-gates-observability--project-leyden)

**Kestrel** is an opinionated Java framework for building high-performance, cloud-native backend applications. It's designed to provide the massive scalability of non-blocking I/O with the developer experience of simple, synchronous, blocking code.

The core philosophy is **"Write Blocking, Run Async."**

* **Status:** 1.0.0 GA
* **Version:** 1.0.0

## Design Pillars

1.  **Virtual Threads First (Java 25 LTS)**: Designed for Java 25 Project Loom (`ScopedValue` request tracing, JEP 491 `synchronized`-free JDBC pooling, and Project Leyden AOT Cache + Compact Object Headers) on top of Helidon `4.5.7` Níma SE.
2.  **No Magic, No Reflection**: Both programmatic (`MediaCodec<T>` / `JsonCodec<T>`) and AOT (`kestrel-aot-core`) modes operate with zero runtime reflection and zero `ServiceLoader` lookups, ensuring rapid startup and minimal memory allocation.
3.  **Compile-Time Safety & Architectural Guardrails**: Public APIs carry JSpecify `@NullMarked` contracts checked at build time by Error Prone + NullAway, paired with ArchUnit architectural/thread-safety rules and Pitest mutation testing.

## Project Structure

Kestrel follows a strict symmetrical **Triple-Module** pattern (`-api` metadata, AOT processor, and programmatic runtime):

*   **Core Stack**:
    *   **`kestrel-core`**: Programmatic engine with zero-reflection `MediaCodec<T>` SPI, RFC 9457 `ProblemDetail` / `ProblemDetailMapper`, global & group-scoped `ExceptionMapper` / `ExceptionHandler`, return-style `Response<T>` / `ResultHandler<T>`, `Kestrel.run()` bootstrap SPI, `LifecycleComponent` reverse-order shutdown, Java 25 `ScopedValue` `TraceContext`, zero-preview virtual-thread structured concurrency (`TaskScope`, `Subtask`, `ScopeException`, `ScopeTimeoutException`) & `Bulkhead`, structured JSON logging & `AccessLogFilter`, pagination primitives (`PageRequest`, `Page<T>`, `CursorPage<T>`), virtual-thread SSE (`SseEvent`, `SseEmitter`), bounded RFC 7578 multipart uploads, HTTP compression & ETag caching (`CompressionFilter`, `ConditionalGetFilter`, `CacheControl`, `Etag`), and typesafe `Config` / `ConfigReader<T>` / `ConfigRef<T>`.
    *   **`kestrel-aot-core-api`**: Core AOT annotations (`@Kestrel`, `@Path`, `@Get`, `@Post`, `@ExceptionHandler`, `@Singleton`, `@Factory`, `@Bean`, `@Inject`, `@Named`, `@ConfigPrefix`, `@DefaultValue`, `@Value`, `@Bulkhead`, `@Pagination`, `@Sse`, `@Multipart`, `@Part`, `@Compress`, `@CacheControl`, etc.) and extension SPI (`RouteGuardGenerator`).
    *   **`kestrel-aot-core`**: Central AOT orchestrator generating direct `*_RouteProvider` (with controller-scoped `@ExceptionHandler` dispatch), `<Record>_ConfigReader`, Java 25 pattern-matching `KestrelGeneratedExceptionMapper`, flat compile-time DI wiring & lifecycle registration, and `<App>_AotApplication implements KestrelApplication`.
*   **Media Ecosystem**:
    *   **`kestrel-media-json`** / **`kestrel-aot-media-json(-api)`**: Zero-reflection JSON runtime (`JsonCodec<T>` / `JsonTypes`) and compile-time `@Json` processor backed by Avaje JsonB `3.16`.
*   **Feature Ecosystem**:
    *   **`kestrel-features-cache`** / **`kestrel-aot-features-cache(-api)`**: Bounded TTL/LRU `Cache<K, V>` with singleflight miss coalescing, `CacheStats`, optional `CacheHealthCheck`, and `@CacheSpec` `@Named` bean codegen.
    *   **`kestrel-features-config`** / **`kestrel-aot-features-config(-api)`**: External files, YAML, Kubernetes ConfigMap/Secret directories, and live-reloading configuration (`DynamicConfig` / `DynamicConfigBuilder` and repeatable `@ConfigSource`).
    *   **`kestrel-features-cors`** / **`kestrel-aot-features-cors(-api)`**: Immutable, library-agnostic programmatic (`Cors`) and declarative (`@Cors`) Cross-Origin Resource Sharing.
    *   **`kestrel-features-http-client`** / **`kestrel-aot-features-http-client(-api)`**: Virtual-thread-native outbound HTTP client (`KestrelHttpClient`) with `RetryPolicy`, `CircuitBreaker`, `Bulkhead`, and declarative `@HttpClient` (`@Retry`, `@CircuitBreaker`, `@Timeout`) interfaces.
    *   **`kestrel-features-idempotency`** / **`kestrel-aot-features-idempotency(-api)`**: Zero-reflection `Idempotency-Key` deduplication (`IdempotencyFilter`, `InMemoryIdempotencyStore`, optional `JdbcIdempotencyStore`) with SHA-256 payload fingerprinting (`409`/`422`/`413`) and `@Idempotent`.
    *   **`kestrel-features-jdbc`** / **`kestrel-aot-features-jdbc(-api)`**: Virtual-thread-safe HikariCP facade (`Database`, dual writer/reader pools, `ScopedValue` `inTransaction`, `DatabaseMigrations`, `Transaction`, `Row`, `RowMapper<T>`, `DatabaseHealthCheck`) and compile-time `@RowMapped`, `@Repository`, `@Migrations`, `@Query` codegen.
    *   **`kestrel-features-locks`** / **`kestrel-aot-features-locks(-api)`**: Distributed lease locking (`LockManager`, `InMemoryLockManager`, optional `JdbcLockManager`, `LockHealthCheck`) with monotonic fencing tokens, virtual-thread polling, auto-renewal, and `@DistributedLock`.
    *   **`kestrel-features-mapping`** / **`kestrel-aot-features-mapping(-api)`**: Zero-reflection `RecordMapper<S, T>` SPI and compile-time `@Mapper` / `@Mapping` record conversion.
    *   **`kestrel-features-messaging`** / **`kestrel-aot-features-messaging(-api)`**: Broker-agnostic messaging (`Message`, `MessagePublisher`, `InMemoryMessageBus`, optional `KafkaMessagePublisher`/`KafkaMessageConsumer`, `OutboxMessageBridge`, `MessagingHealthCheck`) with `TraceContext` propagation and `@MessageListener`.
    *   **`kestrel-features-observability`** / **`kestrel-aot-features-observability(-api)`**: Health checks (`/observe/health*`), metrics (`/observe/metrics`), tracing, structured JSON logging, and access logs (`Observability`, `@Observe`, `@HealthCheck`).
    *   **`kestrel-features-openapi`** / **`kestrel-aot-features-openapi(-api)`**: Zero-reflection OpenAPI 3.1 immutable document model, deterministic JSON/YAML renderers (`/openapi.json`, `/openapi.yaml`), optional CDN UI (`SWAGGER_UI` / `SCALAR`), and compile-time spec generation (`@OpenApi`, `@Operation`, `@ApiResponse`, `@Tag`, `@Schema`).
    *   **`kestrel-features-outbox`** / **`kestrel-aot-features-outbox(-api)`**: Transactional outbox (`Outbox`, `OutboxRelay`, `OutboxDispatcher`, `OutboxHealthCheck`) with `FOR UPDATE SKIP LOCKED` leasing, exponential backoff, `DEAD_LETTER` tracking, and `@OutboxRelay` / `@OutboxHandler` Java 25 `switch` codegen.
    *   **`kestrel-features-rate-limit`** / **`kestrel-aot-features-rate-limit(-api)`**: Lock-free CAS token-bucket `RateLimiter` with bounded key tracking, `X-RateLimit-*` headers, HTTP `429` `ProblemDetail` enforcement, and `@RateLimit`.
    *   **`kestrel-features-scheduling`** / **`kestrel-aot-features-scheduling(-api)`**: Virtual-thread background scheduler (`Scheduler`, `CronExpression`, `OverlapPolicy`, `TaskStats`, optional `SchedulerHealthCheck`) with fresh `TraceContext` per run, graceful shutdown draining, and compile-time `@Scheduled` wiring.
    *   **`kestrel-features-security`** / **`kestrel-aot-features-security(-api)`**: Zero-reflection JWT/JWKS authentication, `ScopedValue<Principal>` `SecurityContext`, RBAC, and fine-grained permissions (`@Authenticated`, `@RolesAllowed`, `@RequiresPermission`, `@Authorize`).
    *   **`kestrel-features-static-files`** / **`kestrel-aot-features-static-files(-api)`**: Composable programmatic (`StaticFiles`) and declarative (`@StaticFiles`) classpath asset serving.
    *   **`kestrel-features-validation`** / **`kestrel-aot-features-validation(-api)`**: Zero-reflection programmatic (`Validator<T>`, `Validation`) and compile-time `@Valid` constraint validation (`@NotNull`, `@NotBlank`, `@NotEmpty`, `@Size`, `@Min`, `@Max`, `@Positive`, `@PositiveOrZero`, `@Pattern`, `@Email`).
    *   **`kestrel-features-websocket`** / **`kestrel-aot-features-websocket(-api)`**: Virtual-thread-native WebSockets (`WebSockets`, `WebSocketSession`, `WebSocketRooms`, `WebSocketSecurity`) with `TraceContext`/`SecurityContext` `ScopedValue` propagation, fragment reassembly, and `@WebSocket` / `@OnOpen` / `@OnMessage` / `@OnClose` / `@OnError` codegen.
*   **Distribution Packaging**:
    *   **`kestrel-bom`**: Standalone Bill of Materials pinning all Kestrel modules and companion build artifacts (`avaje-jsonb-generator`, `jspecify`).
    *   **`kestrel-aot-processors`**: Single-coordinate annotation processor bundle for Maven `<annotationProcessorPaths>` and Gradle `annotationProcessor(...)`.
    *   **`kestrel-starter-web`** / **`kestrel-starter-aot-web`**: Optional thin starters bundling core HTTP, JSON, validation, observability, CORS, and config (with `-api` annotations in `kestrel-starter-aot-web` and zero processor leakage).
*   **Testing, Examples & Guardrails**:
    *   **`kestrel-testing` / `kestrel-aot-testing`**: Zero-reflection integration and slice testing (`@KestrelTest`, `@KestrelAotTest(controllers = ...)`, `@MockBean`, and `KestrelClient` with `expectProblemDetail(...)`).
    *   **`kestrel-example` / `kestrel-aot-example`**: Full-stack reference programmatic and AOT microservices exercising JDBC migrations/repositories, caching, rate limiting, idempotency, transactional outbox, distributed locks, HTTP compression/ETags, WebSockets, messaging, security, and OpenAPI.
    *   **`kestrel-performance-tests`**: Gatling load simulations, JFR virtual-thread/allocation audit CLI (`PerformanceAuditCli`), and regression guardrails.
    *   **`kestrel-architecture-tests`**: ArchUnit suite enforcing Facade Integrity, Zero Reflection, Triple-Module Symmetry, Packaging/BOM Integrity, and Thread-Safety / Virtual-Thread Hygiene.

## Using Kestrel (Maven & Gradle)

### Repository Setup (GitHub Packages)

Kestrel `1.0.0` is published via **GitHub Packages** (`https://maven.pkg.github.com/lbertrand/kestrel`). Note that GitHub Packages requires a GitHub Personal Access Token (`read:packages` scope) even for public repositories.

Add the repository to your `pom.xml`:

```xml
<repositories>
    <repository>
        <id>github</id>
        <url>https://maven.pkg.github.com/lbertrand/kestrel</url>
    </repository>
</repositories>
```

And configure credentials in `~/.m2/settings.xml`:

```xml
<settings>
    <servers>
        <server>
            <id>github</id>
            <username>YOUR_GITHUB_USERNAME</username>
            <password>YOUR_GITHUB_PAT_WITH_READ_PACKAGES</password>
        </server>
    </servers>
</settings>
```

### Dependencies

Import `kestrel-bom` for version alignment, add `kestrel-starter-aot-web` (or individual modules), and configure `kestrel-aot-processors` as a single annotation processor coordinate:

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>io.kestrel</groupId>
            <artifactId>kestrel-bom</artifactId>
            <version>1.0.0</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>

<dependencies>
    <dependency>
        <groupId>io.kestrel</groupId>
        <artifactId>kestrel-starter-aot-web</artifactId>
    </dependency>
</dependencies>

<build>
    <plugins>
        <plugin>
            <groupId>org.apache.maven.plugins</groupId>
            <artifactId>maven-compiler-plugin</artifactId>
            <configuration>
                <annotationProcessorPaths>
                    <path>
                        <groupId>io.kestrel</groupId>
                        <artifactId>kestrel-aot-processors</artifactId>
                        <version>${kestrel.version}</version>
                    </path>
                </annotationProcessorPaths>
            </configuration>
        </plugin>
    </plugins>
</build>
```

Or in Gradle (Kotlin DSL):

```kotlin
repositories {
    mavenCentral()
    maven {
        url = uri("https://maven.pkg.github.com/lbertrand/kestrel")
        credentials {
            username = System.getenv("GITHUB_ACTOR") ?: findProperty("gpr.user") as String?
            password = System.getenv("GITHUB_TOKEN") ?: findProperty("gpr.key") as String?
        }
    }
}

dependencies {
    implementation(platform("io.kestrel:kestrel-bom:1.0.0"))
    implementation("io.kestrel:kestrel-starter-aot-web")
    annotationProcessor("io.kestrel:kestrel-aot-processors")
}
```

Kestrel's AOT processor also enforces virtual-thread, null-safety, routing, validation, security, and immutability guardrails on user beans (`@Path`, `@Singleton`, `@Filter`, `@Factory`, `@Kestrel`) and DTOs (`@Json`, `@RowMapped`, `@Table`, `@ConfigPrefix`) at compile time:
* **Routing & HTTP (`kestrel-aot-core`)**: rejects duplicate/conflicting routes across controllers, multiple HTTP verbs on a handler, `@Body` on `@Get`, and multiple `@Body` parameters on one handler.
* **Validation (`kestrel-aot-features-validation`)**: catches forgotten `@Valid` on constrained `@Body` DTOs.
* **Security (`kestrel-aot-features-security`)**: rejects security annotations on non-route methods or `private`/`static` handlers, class-level security on non-controllers, and duplicate values in `@RolesAllowed` / `@RequiresPermission`.
* **Bean & DTO Hygiene (`AppHygieneAotExtension`)**: forbids `synchronized` methods, mutable (`public` or non-`final`) fields on shared beans/DTOs, raw types (`List`, `Set`, `Map`, `Collection`, `Optional`), `ThreadLocal`, legacy `java.sql.{Date,Timestamp,Time}` and mutable collection fields, `Optional` fields on beans or `@Json` DTOs, and `@Nullable Optional`; configure via `-Akestrel.guardrails=strict|warn|off` (default `strict`).
* **Programmatic Mode (`KestrelGuardrails`)**: call `KestrelGuardrails.check("com.myapp")` in any JUnit test (`kestrel-testing`) to enforce virtual-thread, immutability, zero-reflection, and facade hygiene rules on programmatic applications.

## Building from Source

Kestrel uses Apache Maven and requires **Java 25 LTS**.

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

## Virtual-Thread JDBC, Validation & Slice Testing

Kestrel generates zero-reflection `RowMapper<T>` and `Validator<T>` implementations at compile time and supports fast slice integration tests via `@KestrelAotTest(controllers = ...)` and `@MockBean`:

```java
import io.kestrel.aot.jdbc.Column;
import io.kestrel.aot.jdbc.RowMapped;
import io.kestrel.aot.validation.NotBlank;
import io.kestrel.aot.validation.Valid;
import io.kestrel.json.Json;

@RowMapped
public record NoteRow(long id, @Column("body_text") String text) {}

@Json
public record NoteResponse(long id, String text) {}

@Json
public record CreateNoteRequest(@NotBlank String text) {}

// In @Path("/notes") controller:
// @Post @Json public Response<NoteResponse> create(@Valid @Body CreateNoteRequest input) { ... }
```

```java
@KestrelAotTest(controllers = MyRoutes.class)
class MyRoutesSliceTest {
    @MockBean MyService service;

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

## Quality Gates, Observability & Project Leyden

*   **Full 71-Module Verification** (Spotless, Checkstyle, Enforcer, strict `-Xlint`/`-Werror`, Error Prone + `CheckReturnValue` + 100% `@NullMarked` NullAway + Concurrency checks, Surefire, JaCoCo `>= 90%` line / `>= 80%` complexity, and ArchUnit):
    ```shell
    ./scripts/verify-quality-gates.sh
    ```
*   **Java 25 Project Leyden AOT Cache & Compact Object Headers**:
    ```shell
    ./scripts/build-leyden-cache.sh
    ./scripts/benchmark-leyden.sh
    # Or directly on the shaded showcase JAR:
    java -XX:+UseCompactObjectHeaders -XX:AOTCache=kestrel-aot-example.aot -jar kestrel-aot-example/target/kestrel-aot-example-1.0.0-jar-with-dependencies.jar
    ```
*   **Packaging & Containers**:
    *   Use `maven-shade-plugin` with `ServicesResourceTransformer` when building fat JARs (to preserve Helidon/Avaje/Kestrel `META-INF/services/*` entries).
    *   Kestrel binds to `localhost` by default; set `SERVER_HOST=0.0.0.0` inside Docker/Kubernetes containers.
*   **Mutation Testing (`>= 85%`) & Security Audit (OWASP Dependency-Check)**:
    ```shell
    ./scripts/verify-quality-gates.sh --mutation
    ./scripts/verify-quality-gates.sh --security
    ```
*   **Live JFR + Gatling Performance Guardrail** (virtual-thread pinning, `ThreadLocal` allocations, GC pauses, latency/RPS):
    ```shell
    ./scripts/verify-performance-guard.sh --mode aot --profile jdbc
    ```
*   **Deep Dives**: See [Architecture & Design](docs/design.md), [Project Leyden & Compact Headers](docs/features/19_PROJECT_LEYDEN_AND_COMPACT_HEADERS.md), [Performance Audit & Virtual Threads](docs/features/10_PERFORMANCE_AUDIT_AND_VIRTUAL_THREADS.md), and [Modern OSS Tooling & Guardrails](docs/features/11_MODERN_OSS_TOOLING.md).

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

*   **Project Documentation Website**: Set up GitHub Pages using MkDocs for comprehensive project documentation backed by [`docs/design.md`](docs/design.md) and [`docs/features/`](docs/features/).
*   **Release Automation & BOM**: Publish `kestrel-bom` and finalize Maven Central release automation.
