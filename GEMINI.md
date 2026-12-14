# Kestrel Project Context (GEMINI.md)

This file serves as the source of truth for Gemini CLI sessions to maintain architectural integrity and project continuity.

## Strict Architectural Rules
1.  **No Runtime Reflection (Programmatic & AOT)**: Zero magic and zero runtime reflection across both modes. Programmatic primitives are reflection-free by design, and AOT annotations simply generate the exact same programmatic code without boilerplate.
    * **Routing**: Via `kestrel-aot-core` extensions.
    * **Media**: Via delegated compile-time generation to **Avaje JsonB** (hidden behind Kestrel's `MediaCodec<T>` / `@Json` API).
2.  **Facade Integrity**: Never leak Helidon types (like `ServerRequest`) or implementation libraries (like Avaje) to the public API. Handlers must use `io.kestrel.KestrelRequest` and `io.kestrel.KestrelResponse`. DTOs must use `@io.kestrel.json.Json`.
3. **Modern Java Standards**: Strictly target **Java 25 LTS** (Virtual Threads with JEP 491, finalized `ScopedValue`, Project Leyden AOT Cache / Compact Object Headers). Use modern features: `records`, `var`, `switch` expressions, and the `Optional` API.
4.  **Request Handling Model**: Functional handlers must follow the signature `(req, res) -> ...` where `req` is `KestrelRequest` and `res` is `KestrelResponse`.
5.  **Module Responsibility (Colocated AOT)**:
    * Feature-specific AOT logic must reside within the functional AOT module (e.g., validation logic for JSON lives in `kestrel-aot-media-json`).
    * Standard routing annotations (`@Path`, `@Get`, etc.) live in `kestrel-aot-core-api`.
6. **Absolute Symmetrical Modularity**: All extensions must follow a strict "Triple-Module" pattern:
    * **Metadata (API)**: `kestrel-aot-(media|features)-<name>-api` (Annotations/Markers).
    * **AOT Implementation**: `kestrel-aot-(media|features)-<name>` (Processor logic).
    * **Runtime Implementation**: `kestrel-(media|features)-<name>` (Programmatic engine).
    * **Core Stack**: `kestrel-aot-core-api`, `kestrel-aot-core`, `kestrel-core`.
7. **Direct Invocation Rule (AOT)**: Generated code must never use discovery lookups (e.g., `ServiceLoader` or Map-based registries) if the target (Adapter, Codec, Mapper, or Dependency) is known at build-time. It must always generate a direct call to the specific implementation to eliminate reflection and lookup overhead.
8. **Feature Document Structure**: Every new feature or architectural change must be documented in `docs/features/` following a strict numeric prefix (`XX_NAME.md`) and must contain the following sections: **Vision**, **Technical Rationale**, **Specification**, and **Implementation Plan**.

## Testing & Coverage Rules
1. **Mandatory Testing**: Every code change (feature or fix) MUST include corresponding tests.
2. **High Coverage Goal**: Aim for **90%+ line coverage**. While 100% is ideal, prioritize meaningful assertions over covering trivial or unreachable code.
3. **Regression Prevention**: Bug fixes MUST include a regression test that reproduces the bug before the fix.

## Current Implementation State

* **Platform Baseline**: Java 25 LTS, **Helidon `4.5.7` LTS** (Níma SE), and **Avaje JsonB `3.16`**.
* **Tier 0 (Core)**: `kestrel-core` is the programmatic engine with zero-reflection `MediaCodec<T>` / `MediaReader<T>` / `MediaWriter<T>` SPI, full `KestrelRequest` metadata (`header`, `headers`, `cookie`, `cookies`, `method`, `path`, `uri`, `remoteAddress`, zero-reflection `RequestValueConverter`), path-scoped filters (`KestrelFilter.forPathPrefix`, `KestrelBuilder.filter(String, KestrelFilter)`), RFC 9457 `ProblemDetail` (`ProblemDetail.codec()`, `ProblemDetailMapper`, `EntityNotFoundException`, `KestrelConstraintException`, `KestrelResponse.problem(...)`, `Response.problem(...)`), global & group-scoped exception mapping (`ExceptionHandler` / `ExceptionMapper` / `CompositeExceptionMapper` / `Router.exception(...)`), return-style handlers (`Response<T>`, `ResponseHandler`, `ResultHandler<T>`), `KestrelApplication` (`createApp()`, test-only `createApp(Set, Map)`) / `Kestrel.run()` bootstrap SPI, `LifecycleComponent.fromCloseable(...)` with reverse-order shutdown in `HelidonKestrel.stop()`, JDK `System.Logger` server lifecycle logging, Java 25 `ScopedValue` request trace propagation (`TraceContext`, `KestrelRequest.traceId()`, `KestrelRequest.traceContext()`, `HttpHeaderNames.TRACEPARENT` / `X_TRACE_ID`), and zero-reflection typesafe configuration (`Config`, `ConfigReader<T>`, `ConfigRef<T>`, `Config.Subscription`, live `watch` / `onChange`, `ConfigRouteProvider`, `DefaultConfig` 4-tier precedence with profiles, `KestrelBuilder.config()`, and `AutoCloseable` config shutdown), plus zero-preview Java 25 virtual-thread structured concurrency (`io.kestrel.concurrency.TaskScope`, `Subtask`, `ScopeException`, `ScopeTimeoutException`, lock-free `Bulkhead` / `BulkheadFullException` with HTTP 503 RFC 9457 `ProblemDetail` mapping, automatic `TraceContext` and explicit `ScopedValue` propagation), and zero-reflection structured JSON logging & HTTP access logs (`io.kestrel.logging.JsonLogFormatter`, `KestrelLogging`, `AccessLogFilter`, `kestrel.logging.format=json|text`, `kestrel.logging.access-log=true`, `KestrelResponse.statusCode()`), pagination primitives (`PageRequest`, `Page<T>`, `CursorPage<T>`), virtual-thread Server-Sent Events (`SseEvent`, `SseEmitter`, `KestrelResponse.sse(...)`), bounded RFC 7578 multipart uploads (`MultipartPart`, `MultipartForm`, `MultipartParser`, `KestrelRequest.multipart(...)`, `PayloadTooLargeException` with HTTP 413 RFC 9457 `ProblemDetail` mapping), and HTTP compression & conditional caching (`CacheControl`, `Etag`, `CompressionFilter`, `ConditionalGetFilter`, `KestrelResponse.notModified(...)`, `Response.notModified(...)`).
* **AOT Engine**: `kestrel-aot-core` orchestrates build-time generation, compiling routes (with `RouteValidation` catching duplicate/conflicting routes, multi-verb handlers, `@Body` on `@Get`, and multiple `@Body` params, plus `@HeaderParam`/`@CookieParam` via `RouteParameterCodegen`, `Response<T>` unwrapping, `ProblemDetailMediaGenerator` `res.problem(...)` support, `@Bulkhead` route codegen (`BulkheadCodegen`), `@Pagination`/`@Sse`/`@Multipart`/`@Part` validation and codegen (`HttpPrimitivesCodegen`), `@Compress`/`@CacheControl` (`HttpCachingAotExtension`, `HttpCachingCodegen`), decoupled `RouteGuardGenerator` SPI in `kestrel-aot-core-api`, and `*_RouteProvider(Controller)` constructors) into `*_RouteProvider`, ordered/path-scoped `@Filter` classes (`FilterAotExtension`) into `builder.filter(...)`, `@ConfigPrefix` / `@DefaultValue` records into zero-reflection `<Record>_ConfigReader` implementations with startup controller/route injection (`RouteProvider.configure(Router, Config)`, including live `ConfigRef<T>` binding via `startupConfig.watch(...)`) and extended `@Value` types (`boolean`, `double`, `Duration`, `List<String>`), global & controller-scoped `@ExceptionHandler` methods into Java 25 pattern-matching `switch` dispatch (`KestrelGeneratedExceptionMapper` / `*_RouteProvider`), compile-time flat bean & lifecycle wiring (`@Singleton`, `@Factory`, `@Bean`, `@Inject`, `@Named`, `BeanWiringExtension`, `BeanGraphPlanner`, `QualifierSupport`, `BeanWiringContext`, automatic `LifecycleComponent`/`AutoCloseable` registration), `@PersistenceMarker` vs. `@MediaMarker` separation enforcement (`BoundaryValidationAotExtension`), compile-time user bean & DTO hygiene guardrails (`AppHygieneAotExtension` controlled via `-Akestrel.guardrails=strict|warn|off`, enforcing virtual-thread, immutability, null-safety, non-raw-type, and non-`java.sql`-date rules), and direct extension contributions (`KestrelAotExtension.contributeToApplication`) into `<App>_AotApplication implements KestrelApplication` with zero runtime `ServiceLoader` lookups.
* **Media Ecosystem**:
    *   `kestrel-aot-media-json-api`: Generic JSON annotations (`@io.kestrel.json.Json`).
    *   `kestrel-aot-media-json`: Pure compile-time AOT processor bridging `@io.kestrel.json.Json` DTOs and routes/exception handlers to Avaje JsonB `3.16` and emitting direct `MediaCodec<T>` route code (not needed at runtime).
    *   `kestrel-media-json`: Zero-reflection JSON runtime (`JsonCodec<T>` / `JsonTypes`) implementing `MediaCodec<T>` backed by Avaje JsonB `3.16`, shared by both Programmatic and AOT modes (Yasson and dynamic `MediaSupport`/`MediaContext` removed).
* **Feature Ecosystem**:
    *   `kestrel-features-static-files`: High-performance programmatic asset serving (`StaticFiles`).
    *   `kestrel-features-validation`: Zero-reflection programmatic request validation (`Validator<T>`, `Validation`, `ValidationContext`).
    *   `kestrel-features-observability`: Library-agnostic `Observability` feature (`HealthCheck`, `HealthResult`, `HealthStatus`, `HealthCheckType`, `NamedHealthCheck`) wrapping Helidon `ObserveFeature` (`/observe/health*`, `/observe/metrics`, tracing).
    *   `kestrel-features-outbox`: Zero-reflection transactional outbox (`Outbox`, `OutboxEvent`, `OutboxDispatcher`, `OutboxRelay`, `OutboxStats`, optional `OutboxHealthCheck`) composing `Database` ambient `ScopedValue` transactions and `Scheduler` with `FOR UPDATE SKIP LOCKED` / fallback leasing, exponential backoff retries, and `DEAD_LETTER` tracking.
    *   `kestrel-features-openapi`: Zero-reflection OpenAPI 3.1 immutable document model (`OpenApiDocument`, `OpenApiSchema`, `OpenApiOperation`), deterministic JSON/YAML renderers, and pre-rendered `OpenApi` `RouteProvider` (`/openapi.json`, `/openapi.yaml`, optional CDN `OpenApiUi`).
    *   `kestrel-features-rate-limit`: Lock-free CAS token-bucket rate limiter (`RateLimiter`, `RateLimitKey`, `RateLimitDecision`, `RateLimitExceededException`) with bounded key tracking, `X-RateLimit-*` / `Retry-After` headers, HTTP `429` RFC 9457 `ProblemDetail` filter, and `exceptionMapper()`.
    *   `kestrel-features-scheduling`: Zero-reflection virtual-thread background scheduler (`Scheduler`, `TaskConfigurator`, `CronExpression`, `OverlapPolicy`, `TaskStats`, optional `SchedulerHealthCheck`) implementing `LifecycleComponent` with fresh `TraceContext` per run.
    *   `kestrel-features-cache`: Zero-reflection bounded TTL/LRU cache (`Cache<K, V>`, `CacheStats`, `CacheLoadException`, optional `CacheHealthCheck`) with singleflight miss coalescing and `LifecycleComponent` shutdown.
    *   `kestrel-features-config`: Library-agnostic dynamic configuration provider (`DynamicConfig` / `DynamicConfigBuilder`) backed internally by Helidon Config `4.5.7` + YAML with file watching, polling, and Kubernetes directory support.
    *   `kestrel-features-cors`: Immutable, library-agnostic programmatic CORS feature (`Cors`).
    *   `kestrel-features-http-client`: Virtual-thread-native, zero-reflection outbound HTTP client (`KestrelHttpClient`, `HttpClientConfig`, `HttpClientRequest`, `HttpClientResponse`, `HttpClientException`, `RetryPolicy`, `CircuitBreaker`, `CircuitOpenException`, `Bulkhead`, and `retry.*`/`circuit-breaker.*`/`bulkhead.*` config keys) with `MediaCodec<T>`, `TraceContext` propagation, and RFC 9457 `ProblemDetail` decoding.
    *   `kestrel-features-idempotency`: Zero-reflection `Idempotency-Key` filter (`IdempotencyFilter`, `IdempotencyStore`, `IdempotencyRecord`, `ClaimResult`, `InMemoryIdempotencyStore`, optional `JdbcIdempotencyStore`) with SHA-256 payload fingerprinting (`409` in-flight / `422` hash mismatch / `413` body bound / `Idempotency-Replayed: true`).
    *   `kestrel-features-jdbc`: Zero-reflection virtual-thread JDBC facade (`Database`, `DatabaseConfig`, `DatabaseStats`, `DatabaseException`, `Row`, `RowMapper<T>`, `QueryOperations`, `CrudRepository<T, K>`, `Transaction`, `TransactionContext`, `DatabaseHealthCheck`, default `SqlGuard` `SELECT *` rejection, dual primary/reader pool routing via `Database.create(writerConfig, readerConfig)` / `writer()` / `hasReaderPool()` / `readerStats()`, Java 25 `ScopedValue` ambient `inTransaction(...)` / `inTransactionReadOnly(...)`, and zero-reflection SQL migrations via `Migration`, `MigrationResult`, `MigrationException`, `DatabaseMigrations`, `DatabaseConfig.Builder.migrations(...)`, and automatic `Database.start()` execution) wrapping HikariCP (JEP 491).
    *   `kestrel-features-locks`: Zero-reflection distributed lease locking (`LockManager`, `LockLease`, `LockBusyException`, `InMemoryLockManager`, optional `JdbcLockManager`, optional `LockHealthCheck`) with monotonic fencing tokens, virtual-thread polling, and optional auto-renewal.
    *   `kestrel-features-mapping`: Zero-reflection functional record mapper SPI (`RecordMapper<S, T>` with `mapList`, `mapSet`, `mapOptional`, `andThen`, and `identity`).
    *   `kestrel-features-messaging`: Zero-reflection broker-agnostic messaging (`Message`, `MessagePublisher`, `MessageHandler`, `MessagingConfig`, `MessagingException`, `InMemoryMessageBus`, optional `KafkaMessagePublisher` / `KafkaMessageConsumer` via `kafka-clients`, optional `OutboxMessageBridge`, optional `MessagingHealthCheck`) with W3C `TraceContext` `ScopedValue` propagation and virtual-thread consumer loops.
    *   `kestrel-features-security`: Zero-reflection security runtime (`Principal`, Java 25 `ScopedValue` `SecurityContext`, `PermissionMatcher`, `Authorization`, `Authenticator`, `RolePermissionResolver`, `AuthorizationPolicy`, `Security.filter` / `Security.exceptionMapper`, `UnauthorizedException` / `ForbiddenException`, and JDK-crypto/JWKS `JwtAuthenticator` supporting `HS256`/`RS256`/`ES256`/`EdDSA`).
    *   `kestrel-features-websocket`: Virtual-thread-native, zero-reflection WebSocket facade (`WebSockets`, `WebSocketSession`, `WebSocketEndpoint`, `WebSocketCloseReason`, `WebSocketHandshake`, `WebSocketUpgradeHandler`, optional `WebSocketSecurity`, `WebSocketRooms`) wrapping Helidon Níma WebSockets with `TraceContext` / `SecurityContext` `ScopedValue` propagation, fragment reassembly, `maxFrameBytes`, and idle timeout enforcement.
    *   `kestrel-aot-features-cache-api`: Repeatable `@CacheSpec` / `@CacheSpecs` metadata annotations (`@io.kestrel.aot.cache`).
    *   `kestrel-aot-features-cache`: Compile-time `@CacheSpec` validation and `<Owner>_CacheFactory` `@Bean @Named` `Cache<K, V>` codegen (`CacheAotExtension`).
    *   `kestrel-aot-features-config-api`: Repeatable `@ConfigSource` metadata annotation (`@io.kestrel.aot.config.ConfigSource`).
    *   `kestrel-aot-features-config`: Compile-time `@ConfigSource` validation and direct `DynamicConfig.builder()` wiring (`ConfigAotExtension`, eliminating runtime `ServiceLoader` lookups).
    *   `kestrel-aot-features-cors-api`: `@Cors` metadata annotation (`@io.kestrel.aot.cors.Cors`).
    *   `kestrel-aot-features-cors`: Compile-time `@Cors` validation and direct `Cors` feature wiring (`CorsAotExtension`).
    *   `kestrel-aot-features-http-client-api`: `@HttpClient`, `@Retry`, `@CircuitBreaker`, and `@Timeout` declarative client metadata (`@io.kestrel.aot.httpclient`).
    *   `kestrel-aot-features-http-client`: Compile-time `<Interface>_HttpClientImpl` `@Singleton` generator (`HttpClientAotExtension`, `HttpClientClassGenerator`, `HttpClientResilienceValidator`) with `@Retry`/`@CircuitBreaker`/`@Timeout`/`@Bulkhead` validation and direct codegen.
    *   `kestrel-aot-features-idempotency-api`: `@Idempotent` (`ttl`, `required`, `header`) route metadata annotation (`@io.kestrel.aot.idempotency.Idempotent`).
    *   `kestrel-aot-features-idempotency`: Compile-time `@Idempotent` validation and direct `IdempotencyFilter` + `IdempotencyStore` wiring (`IdempotencyAotExtension`, using `BeanWiringContext.resolveOptional(...)` with default `InMemoryIdempotencyStore` fallback).
    *   `kestrel-aot-features-jdbc-api`: `@RowMapped`, `@Column`, `@Table`, `@Id`, `@Repository` (`database` qualifier), `@Query`, `@Insert`, `@Update`, `@Delete`, and `@Migrations` metadata annotations (`@io.kestrel.aot.jdbc`, with `@PersistenceMarker` boundary markers).
    *   `kestrel-aot-features-jdbc`: Compile-time `<Record>_RowMapper`, `@Singleton` `<Interface>_Impl` repository/`CrudRepository` generators (`RowMapperAotExtension`, `RepositoryAotExtension`, `RepositorySpecAnalyzer`, `SqlStatementParser`, `SqlProjectionValidator`, `JdbcBoundaryValidator`), and compile-time `@Migrations` SQL discovery/validation/codegen (`MigrationsAotExtension`, `MigrationFileParser`, generated `<Owner>_MigrationsLifecycle` `@Singleton` `LifecycleComponent`) with `@MediaMarker` separation, SQL projection hygiene checks, and `@Repository(database = "...")` qualified `@Named` `Database` constructor wiring.
    *   `kestrel-aot-features-locks-api`: `@DistributedLock` and `BusyPolicy` (`SKIP`, `THROW`) metadata annotations (`@io.kestrel.aot.locks`).
    *   `kestrel-aot-features-locks`: Compile-time `@DistributedLock` validation and zero-reflection `<Owner>_Locked` delegate codegen (`LocksAotExtension`).
    *   `kestrel-aot-features-mapping-api`: `@Mapper`, repeatable `@Mapping`, and `@Mappings` source-retained metadata annotations (`@io.kestrel.aot.mapping`).
    *   `kestrel-aot-features-mapping`: Compile-time `@Singleton` `<Interface>_Impl` record mapper generator (`MapperAotExtension`, `MapperSpecAnalyzer`, `MappingSourceResolver`, `MappingTypeAdapter`, `MappingConstantParser`, `MapperClassGenerator`) with zero cross-feature coupling.
    *   `kestrel-aot-features-messaging-api`: `@MessageListener` (`topic`, `groupId`, `concurrency`) metadata annotation (`@io.kestrel.aot.messaging`).
    *   `kestrel-aot-features-messaging`: Compile-time `@MessageListener` validation, hoisted `JsonCodec<T>` decoding, and direct `KafkaMessageConsumer` / `InMemoryMessageBus` wiring (`MessagingAotExtension`).
    *   `kestrel-aot-features-observability-api`: `@Observe` (`jsonLogging`, `accessLog`) and `@HealthCheck` metadata annotations (`io.kestrel.aot.observability`).
    *   `kestrel-aot-features-observability`: Compile-time `@Observe` / `@HealthCheck` validation and direct `Observability` feature, `KestrelLogging.enableJson()`, and `AccessLogFilter.defaults()` wiring (`ObservabilityAotExtension`).
    *   `kestrel-aot-features-outbox-api`: `@OutboxRelay` and `@OutboxHandler` compile-time metadata annotations (`@io.kestrel.aot.outbox`).
    *   `kestrel-aot-features-outbox`: Compile-time `@OutboxRelay` / `@OutboxHandler` validation, `<Owner>_OutboxFactory` (`@Bean Outbox`) codegen, hoisted `JsonCodec<T>` payload decoding, and Java 25 `switch` `OutboxDispatcher` + `OutboxRelay` wiring (`OutboxAotExtension`).
    *   `kestrel-aot-features-openapi-api`: `@OpenApi`, `OpenApiUiMode`, `@Operation`, `@ApiResponse`/`@ApiResponses`, `@Tag`, and `@Schema` metadata annotations (`@io.kestrel.aot.openapi`).
    *   `kestrel-aot-features-openapi`: Compile-time `META-INF/kestrel/openapi.{json,yaml}` generation (`OpenApiAotExtension`, `OpenApiRouteAnalyzer`, `OpenApiSchemaExtractor`, `OpenApiHttpPrimitivesSupport` for `@Pagination`/`Page<T>`/`CursorPage<T>`/`@Sse`/`@Multipart`/`@Part`) and direct `OpenApi.fromClasspath(...)` wiring.
    *   `kestrel-aot-features-rate-limit-api`: `@RateLimit` (`requests`, `per`, `key`, `header`, `burst`) metadata annotation (`@io.kestrel.aot.ratelimit`).
    *   `kestrel-aot-features-rate-limit`: Compile-time `@RateLimit` validation (`RateLimitAotExtension`), `RateLimiter.exceptionMapper()` app wiring, and direct `RateLimiter` route-guard emission (`RateLimitRouteGuardGenerator`).
    *   `kestrel-aot-features-scheduling-api`: `@Scheduled` metadata annotation (`@io.kestrel.aot.scheduling.Scheduled` with `every`, `fixedDelay`, `initialDelay`, `cron`, `zone`, `overlap`, `name`).
    *   `kestrel-aot-features-scheduling`: Compile-time `@Scheduled` validation and direct `Scheduler` wiring (`ScheduledAotExtension`), including `@DistributedLock` wrapping (`ScheduledLockSupport`).
    *   `kestrel-aot-features-security-api`: `@Authenticated`, `@RolesAllowed`, `@RequiresPermission`, `@Authorize`, and `Match` metadata annotations (`@io.kestrel.aot.security`).
    *   `kestrel-aot-features-security`: Compile-time route guard/policy/principal codegen (`SecurityRouteGuardGenerator`), target/duplicate-value validation, and `KestrelSecurityFilter` + `Security.exceptionMapper()` app wiring (`SecurityAotExtension`).
    *   `kestrel-aot-features-static-files-api`: Repeatable `@StaticFiles` metadata annotation (`@io.kestrel.aot.staticfiles.StaticFiles`).
    *   `kestrel-aot-features-static-files`: AOT validation and direct builder contribution (`StaticFilesAotExtension`).
    *   `kestrel-aot-features-validation-api`: Library-agnostic validation metadata annotations (`@Valid`, `@NotNull`, `@NotBlank`, `@NotEmpty`, `@Size`, `@Min`, `@Max`, `@Positive`, `@PositiveOrZero`, `@Pattern`, `@Email`).
    *   `kestrel-aot-features-validation`: Compile-time `*_Validator` class generation, direct route parameter validation, and forgotten `@Valid` detection on constrained `@Body` DTOs (`ValidationAotExtension`, `ValidationParameterGenerator`, respecting `-Akestrel.guardrails=strict|warn|off`).
    *   `kestrel-aot-features-websocket-api`: `@WebSocket`, `@OnOpen`, `@OnMessage`, `@OnClose`, and `@OnError` metadata annotations (`@io.kestrel.aot.websocket`).
    *   `kestrel-aot-features-websocket`: Compile-time `@WebSocket` validation, `<Endpoint>_WebSocketEndpoint` adapter codegen with hoisted `JsonCodec<T>`, and direct `WebSockets.builder()` wiring (`WebSocketAotExtension`, `WebSocketEndpointCodegen`).
* **Testing**: `kestrel-testing` (meta-annotation-aware `@KestrelTest` via JUnit `AnnotationSupport.findAnnotation`, `KestrelClient.options(...)`, `KestrelClient.port()` / `baseUri()`, `KestrelClientRequest.bearerToken(...)`, `KestrelClientResponse.header(...)`, `expectNoHeader(...)`, `expectProblemDetail(...)`, and `KestrelGuardrails` programmatic-mode virtual-thread/immutability/zero-reflection verification) and `kestrel-aot-testing` (`@KestrelAotTest(controllers = ...)` slice filtering, library-agnostic `@MockBean`, `KestrelAotTestExtension`, and `AotAppProvider` delegating directly to generated `KestrelApplication`) provide zero-reflection integration testing utilities using `MediaReader<T>` / `MediaWriter<T>`.
* **Distribution Packaging**: `kestrel-bom` (standalone pure BOM pinning all publishable Kestrel modules, `avaje-jsonb-generator`, and `jspecify`), `kestrel-aot-processors` (single-coordinate annotation processor aggregator for Maven/Gradle), optional thin starters `kestrel-starter-web` and `kestrel-starter-aot-web` (zero processor leakage), enforced by `ModuleSymmetryArchTest` and `PackagingAndBomArchTest`.

## Current Tasks & Roadmap

### Tier 1: Core Enhancements (Complete)
All Tier 1 core enhancements (Phases 1–7, 12, 14–18) are complete.

### Tier 2: IoC & Lifecycle (Complete)
All Tier 2 tasks (Phase 8: compile-time flat bean wiring, lifecycle automation, and slice testing) are complete.

### Tier 3: Cloud-Native & Ecosystem (Complete)
1.  **Phase 9 — Zero-Reflection Virtual-Thread JDBC [DONE]**: Triple-module `Database` (`kestrel-features-jdbc`, `kestrel-aot-features-jdbc-api`, `kestrel-aot-features-jdbc`) wrapping HikariCP (JEP 491) with compile-time `RowMapper<T>` codegen (`docs/features/09_ZERO_REFLECTION_JDBC.md`).
2.  **Phase 19 — Java 25 Project Leyden AOT Cache & Compact Object Headers [DONE]**: Tier-1 fast-startup, warmup, and memory-footprint target (`-XX:AOTCacheOutput` / `-XX:AOTCache`, `-XX:+UseCompactObjectHeaders`), keeping full C2 JIT peak performance and JFR diagnostics (`docs/features/19_PROJECT_LEYDEN_AND_COMPACT_HEADERS.md`).
3.  **Phase 20 — GraalVM Native Image Hardening (Optional Tier 2) [NOT NEEDED]**: Project Leyden AOT Cache & Compact Object Headers on Java 25 (Phase 19) already meet Kestrel's cloud-native startup and memory goals while retaining full C2 JIT peak performance and JFR diagnostics (`docs/features/20_GRAALVM_NATIVE_IMAGE.md`).

## CLI Usage Instructions

*   **New Sessions**: This file is read automatically. Gemini will use this as the "Save Game" state.

*   **Session Continuity**: Use `gemini --list-sessions` and `gemini --resume <ID>` to pick up specific coding threads.

*   **Updating Context**: Use `/memory add "message"` to save significant architectural changes to this document.

*   **Phase Management**: Do not mark a phase as [DONE] without explicit user confirmation. Do not start a new phase without explicit user confirmation.



## Implementation Roadmap

- **Phase 1: Zero-Reflection Media (v2)** [DONE] 👉 See [`01_AOT_MEDIA_TRANSITION.md`](./docs/features/01_AOT_MEDIA_TRANSITION.md)  
  *Goal: Integrate Avaje JsonB for reflection-free JSON on JVM and Native.*

- **Phase 2: Architectural Realignment** [DONE] 👉 See [`02_ARCHITECTURAL_REALIGNMENT.md`](./docs/features/02_ARCHITECTURAL_REALIGNMENT.md)
  *Goal: Establish "Programmatic First" core and absolute symmetrical library-agnostic module hierarchy.*

- **Phase 3: Developer Ergonomics (Part 1)** [DONE] 👉 See [`03_DEVELOPER_ERGONOMICS.md`](./docs/features/03_DEVELOPER_ERGONOMICS.md)  
  *Goal: Add filters/middleware and high-level fluent testing enhancements.*

- **Phase 4: True Zero-Reflection AOT** [DONE] 👉 See [`04_TRUE_ZERO_REFLECTION_AOT.md`](./docs/features/04_TRUE_ZERO_REFLECTION_AOT.md)  
  *Goal: Completely eliminate metadata reflection and framework lookups by switching to direct generated adapter calls.*

- **Phase 5: Typesafe Configuration** [DONE] 👉 See [`05_TYPESAFE_CONFIGURATION.md`](./docs/features/05_TYPESAFE_CONFIGURATION.md)  
  *Goal: Zero-reflection `ConfigReader<T>` record binding with 4-tier precedence and profiles in programmatic mode, plus `@ConfigPrefix` / `@DefaultValue` compile-time reader generation and startup controller injection in AOT.*

- **Phase 6: Developer Ergonomics (Part 2)** [DONE] 👉 See [`06_DEVELOPER_ERGONOMICS_P2.md`](./docs/features/06_DEVELOPER_ERGONOMICS_P2.md)  
  *Goal: Add global exception mapping (`ExceptionMapper` + `@ExceptionHandler`), return-style handlers (`Response<T>`), zero-reflection `Kestrel.run()`, composable `@StaticFiles`, and `@KestrelAotTest`.*

- **Phase 7: RFC 9457 Problem Details** [DONE] 👉 See [`07_PROBLEM_DETAILS.md`](./docs/features/07_PROBLEM_DETAILS.md)  
  *Goal: Implement `io.kestrel.ProblemDetail`, standard domain exceptions, zero-reflection `MediaWriter<ProblemDetail>`, and `KestrelClientResponse` helpers.*

- **Phase 8: AOT DI & Lifecycle Automation** [DONE] 👉 See [`08_AOT_DI_AND_LIFECYCLE.md`](./docs/features/08_AOT_DI_AND_LIFECYCLE.md)  
  *Goal: Compile-time flat constructor wiring (`@Singleton`, `@Factory`, `@Bean`, `@Inject`), automated `LifecycleComponent`/`AutoCloseable` registration, and `@KestrelAotTest(controllers = ...)` + `@MockBean` slice testing.*

- **Phase 9: Zero-Reflection Virtual-Thread JDBC** [DONE] 👉 See [`09_ZERO_REFLECTION_JDBC.md`](./docs/features/09_ZERO_REFLECTION_JDBC.md)  
  *Goal: HikariCP-backed `Database` facade (JEP 491) + compile-time zero-reflection `RowMapper<T>` codegen.*

- **Phase 10: Performance Audit & Virtual Thread Insights** [DONE] 👉 See [`10_PERFORMANCE_AUDIT_AND_VIRTUAL_THREADS.md`](./docs/features/10_PERFORMANCE_AUDIT_AND_VIRTUAL_THREADS.md)  
  *Goal: Deep JFR analysis for allocation/GC pressure, pool queuing, `ThreadLocal` hygiene, Leyden warmup metrics, and pinning guardrails.*

- **Phase 11: Modern OSS Tooling & Quality Guardrails** [DONE] 👉 See [`11_MODERN_OSS_TOOLING.md`](./docs/features/11_MODERN_OSS_TOOLING.md)
  *Goal: Integrate ArchUnit (zero-reflection & facade checks), JSpecify 1.0 + NullAway (Error Prone), and Pitest mutation testing.*

- **Phase 12: Clean Code Enforcement** [DONE] 👉 See [`12_CLEAN_CODE_ENFORCEMENT.md`](./docs/features/12_CLEAN_CODE_ENFORCEMENT.md)
  *Goal: Enforce strict coding standards via Spotless, Checkstyle, OpenRewrite, and JaCoCo coverage gates to ensure long-term maintainability.*

- **Phase 13: Helidon JSON Evaluation & Integration** 👉 See [`13_HELIDON_JSON_INTEGRATION.md`](./docs/features/13_HELIDON_JSON_INTEGRATION.md)  
  *Goal: Evaluate native Helidon JSON (`4.4+`) vs. Avaje JsonB (Evaluated — Option A selected; see Phase 14).*

- **Phase 14: Unified Zero-Reflection Media (`MediaCodec<T>`)** [DONE] 👉 See [`14_UNIFIED_ZERO_REFLECTION_MEDIA.md`](./docs/features/14_UNIFIED_ZERO_REFLECTION_MEDIA.md)  
  *Goal: Upgrade to Helidon `4.5.7` LTS + Avaje JsonB `3.16` and unify Programmatic & AOT media onto zero-reflection `MediaCodec<T>`, eliminating Yasson reflection.*

- **Phase 15: CORS Feature & Scoped Exception Handlers** [DONE] 👉 See [`15_CORS_AND_SCOPED_EXCEPTIONS.md`](./docs/features/15_CORS_AND_SCOPED_EXCEPTIONS.md)  
  *Goal: Add CORS triple-module support (`@Cors` + `kestrel-features-cors`) and optional controller-scoped exception handlers.*

- **Phase 16: Dynamic Configuration** [DONE] 👉 See [`16_DYNAMIC_CONFIGURATION.md`](./docs/features/16_DYNAMIC_CONFIGURATION.md)  
  *Goal: Add live-reload `Config.onChange` / `ConfigRef<T>` refresh SPI, AOT `ConfigRef<T>` injection, and `kestrel-features-config` backed by Helidon Config + YAML.*

- **Phase 17: AOT Type-Safe Request Validation** [DONE] 👉 See [`17_AOT_VALIDATION.md`](./docs/features/17_AOT_VALIDATION.md)  
  *Goal: Generate zero-reflection compile-time bean/parameter validators (`@Valid`, JSR-380 constraints) and provide programmatic `Validator<T>` parity.*

- **Phase 18: Contextual Observability & `ScopedValue`** [DONE] 👉 See [`18_OBSERVABILITY.md`](./docs/features/18_OBSERVABILITY.md)  
  *Goal: Wrap Helidon `ObserveFeature` (`/observe/health`, `/observe/metrics`, tracing) in a library-agnostic Triple-Module with Java 25 `ScopedValue` context propagation.*

- **Phase 19: Project Leyden AOT Cache & Compact Object Headers** [DONE] 👉 See [`19_PROJECT_LEYDEN_AND_COMPACT_HEADERS.md`](./docs/features/19_PROJECT_LEYDEN_AND_COMPACT_HEADERS.md)  
  *Goal: Benchmark and optimize Java 25 startup, warmup, and RSS with `-XX:AOTCacheOutput` / `-XX:AOTCache` and `-XX:+UseCompactObjectHeaders`.*

- **Phase 20: GraalVM Native Image Hardening (Optional Tier 2)** [NOT NEEDED] 👉 See [`20_GRAALVM_NATIVE_IMAGE.md`](./docs/features/20_GRAALVM_NATIVE_IMAGE.md)  
  *Goal: Provide an optional `-Pnative` Maven profile and scoped Helidon Níma reachability metadata for scale-to-zero native binaries.*

- **Phase 21: Complete HTTP Primitives, AOT Filters & Logging** [DONE] 👉 See [`21_HTTP_PRIMITIVES_AOT_FILTERS_AND_LOGGING.md`](./docs/features/21_HTTP_PRIMITIVES_AOT_FILTERS_AND_LOGGING.md)  
  *Goal: Expose request headers, cookies, method, path, and URI on `KestrelRequest`, add path-scoped filters, AOT `@HeaderParam`/`@CookieParam`/`@Filter`, and adopt JDK `System.Logger`.*

- **Phase 22: Production Outbound HTTP Client** [DONE] 👉 See [`22_OUTBOUND_HTTP_CLIENT.md`](./docs/features/22_OUTBOUND_HTTP_CLIENT.md)  
  *Goal: Provide a zero-reflection `KestrelHttpClient` triple-module wrapping `java.net.http.HttpClient` with `MediaCodec<T>` serialization, `TraceContext` propagation, and declarative `@HttpClient` AOT codegen.*

- **Phase 23: AOT JDBC Repositories & Record Binding** [DONE] 👉 See [`23_AOT_JDBC_REPOSITORIES.md`](./docs/features/23_AOT_JDBC_REPOSITORIES.md)  
  *Goal: Add compile-time `@Repository` (`@Query`, `@Insert`, `@Update`, `@Delete`, named record/parameter binding, transaction support), optional `@Table`/`@Id` single-table `CrudRepository`, and strict `@PersistenceMarker`/`@MediaMarker` separation + SQL projection hygiene with zero runtime reflection.*

- **Phase 24: Zero-Reflection Security (JWT / RBAC & Permissions)** [DONE] 👉 See [`24_ZERO_REFLECTION_SECURITY.md`](./docs/features/24_ZERO_REFLECTION_SECURITY.md)  
  *Goal: Provide a library-agnostic `kestrel-features-security` triple-module with `ScopedValue<Principal>`, JWT verification, and compile-time `@Authenticated`, `@RolesAllowed`, and fine-grained `@RequiresPermission` checks.*

- **Phase 25: AOT Zero-Reflection Record Mapping** [DONE] 👉 See [`25_AOT_RECORD_MAPPING.md`](./docs/features/25_AOT_RECORD_MAPPING.md)  
  *Goal: Provide a zero-reflection `RecordMapper<S, T>` and compile-time `@Mapper` / `@Mapping` triple-module for type-safe DB $\leftrightarrow$ API record conversion with `@Singleton` DI and `@MockBean` support.*

- **Phase 26: Distribution Packaging (`kestrel-bom` & Processor Bundle)** [DONE] 👉 See [`26_BOM_AND_PACKAGING.md`](./docs/features/26_BOM_AND_PACKAGING.md)  
  *Goal: Provide `kestrel-bom`, a single-coordinate `kestrel-aot-processors` aggregator, and optional thin web starters for downstream Maven/Gradle ergonomics while preserving Triple-Module isolation.*

- **Phase 27: Framework Hardening, Immutability, Hot-Path Optimization & User-Facing Guardrails** [DONE] 👉 See [`27_HARDENING_IMMUTABILITY_AND_HOT_PATH.md`](./docs/features/27_HARDENING_IMMUTABILITY_AND_HOT_PATH.md)  
  *Goal: Eliminate `javapoet` runtime leakage, cut hot-path allocations/regexes, harden immutability and thread safety, enforce strict `-Xlint`/`-Werror`, `CheckReturnValue`, 100% `@NullMarked` NullAway, and ArchUnit/Pitest checks, and add compile-time user-facing bug catchers (routes, `@Valid`, hygiene, security).*

- **Phase 28: Zero-Reflection OpenAPI 3.1** [DONE] 👉 See [`28_ZERO_REFLECTION_OPENAPI.md`](./docs/features/28_ZERO_REFLECTION_OPENAPI.md)  
  *Goal: Provide triple-module OpenAPI 3.1 schema/spec generation at build time (`META-INF/kestrel/openapi.{json,yaml}`), zero-reflection programmatic `OpenApi` routes (`/openapi.json`, `/openapi.yaml`), and optional CDN UI (`SWAGGER_UI` / `SCALAR`).*

- **Phase 29: Java 25 Structured Concurrency & Background Scheduling** [DONE] 👉 See [`29_STRUCTURED_CONCURRENCY_AND_SCHEDULING.md`](./docs/features/29_STRUCTURED_CONCURRENCY_AND_SCHEDULING.md)  
  *Goal: Provide zero-preview virtual-thread `TaskScope` structured concurrency in `kestrel-core` and a triple-module `Scheduler` / `CronExpression` / `@Scheduled` background scheduling stack with `ScopedValue` propagation and graceful shutdown.*

- **Phase 30: Zero-Reflection SQL Migrations** [DONE] 👉 See [`30_ZERO_REFLECTION_SQL_MIGRATIONS.md`](./docs/features/30_ZERO_REFLECTION_SQL_MIGRATIONS.md)  
  *Goal: Provide zero-reflection, zero-classpath-scanning SQL schema migrations (`DatabaseMigrations`, `Migration`, `MigrationResult`, `MigrationException`, `Database.start()` integration) and compile-time `@Migrations` SQL discovery/validation/SHA-256 codegen.*

- **Phase 31: Outbound HTTP Resilience & Bulkheads** [DONE] 👉 See [`31_OUTBOUND_HTTP_RESILIENCE.md`](./docs/features/31_OUTBOUND_HTTP_RESILIENCE.md)  
  *Goal: Provide lock-free `Bulkhead` / `@Bulkhead` concurrency isolation with HTTP 503 `ProblemDetail` mapping, `RetryPolicy` (exponential backoff, jitter, `Retry-After`, safe-method defaults), lock-free `CircuitBreaker`, and AOT `@Retry` / `@CircuitBreaker` / `@Timeout` codegen.*

- **Phase 32: Cloud-Native Structured JSON Logging & Access Logs** [DONE] 👉 See [`32_STRUCTURED_JSON_LOGGING.md`](./docs/features/32_STRUCTURED_JSON_LOGGING.md)  
  *Goal: Provide zero-reflection, `ThreadLocal`-free single-line JSON log formatting (`JsonLogFormatter`, `KestrelLogging`) and opt-in `AccessLogFilter` enriched with Java 25 `ScopedValue<TraceContext>`, config keys (`kestrel.logging.*`), and `@Observe(jsonLogging, accessLog)` AOT wiring.*

- **Phase 33: Advanced JDBC — Primary/Reader Pools, Ambient Transactions & Qualified Beans** [DONE] 👉 See [`33_ADVANCED_JDBC_TRANSACTIONS_AND_POOLS.md`](./docs/features/33_ADVANCED_JDBC_TRANSACTIONS_AND_POOLS.md)  
  *Goal: Add primary/reader JDBC pool routing (`Database.create(writerConfig, readerConfig)`, `writer()`), explicit Java 25 `ScopedValue` ambient transactions (`inTransaction`/`inTransactionReadOnly`, no `@Transactional` annotation), compile-time `@Named` qualifiers in `kestrel-aot-core`, and `@Repository(database = "...")` wiring.*

- **Phase 34: Pagination Primitives, Server-Sent Events (SSE) & Multipart Uploads** [DONE] 👉 See [`34_PAGINATION_SSE_AND_MULTIPART.md`](./docs/features/34_PAGINATION_SSE_AND_MULTIPART.md)  
  *Goal: Provide zero-reflection pagination (`PageRequest`, `Page<T>`, `CursorPage<T>`), virtual-thread SSE (`SseEvent`, `SseEmitter`, `KestrelResponse.sse`), bounded RFC 7578 multipart parsing (`MultipartForm`, `MultipartPart`, `MultipartParser`, `PayloadTooLargeException` 413), AOT annotations (`@Pagination`, `@Sse`, `@Multipart`, `@Part`), and OpenAPI 3.1 integration.*

- **Phase 35: Bounded Cache & Singleflight (Triple-Module)** [DONE] 👉 See [`35_BOUNDED_CACHE_AND_SINGLEFLIGHT.md`](./docs/features/35_BOUNDED_CACHE_AND_SINGLEFLIGHT.md)  
  *Goal: Provide a zero-reflection bounded TTL/LRU `Cache<K, V>` (`kestrel-features-cache`) with singleflight miss coalescing, `CacheStats`, optional `CacheHealthCheck`, and compile-time `@CacheSpec` (`kestrel-aot-features-cache-api` / `kestrel-aot-features-cache`) `@Named` bean + `LifecycleComponent` codegen.*

- **Phase 36: Rate Limiting (Triple-Module)** [DONE] 👉 See [`36_RATE_LIMITING.md`](./docs/features/36_RATE_LIMITING.md)  
  *Goal: Provide a lock-free CAS token-bucket `RateLimiter` (`kestrel-features-rate-limit`) with bounded key tracking, `X-RateLimit-*` / `Retry-After` headers, HTTP `429` RFC 9457 `ProblemDetail` enforcement, and compile-time `@RateLimit` (`kestrel-aot-features-rate-limit-api` / `kestrel-aot-features-rate-limit`) `RouteGuardGenerator` codegen.*

- **Phase 37: Idempotency Keys (Triple-Module)** [DONE] 👉 See [`37_IDEMPOTENCY_KEYS.md`](./docs/features/37_IDEMPOTENCY_KEYS.md)  
  *Goal: Provide zero-reflection `Idempotency-Key` deduplication (`IdempotencyFilter`, `IdempotencyStore`, `InMemoryIdempotencyStore`, optional `JdbcIdempotencyStore`) with SHA-256 payload fingerprinting, `409`/`422`/`413` RFC 9457 `ProblemDetail` enforcement, `FilterChain.next(req, res)`, and compile-time `@Idempotent` AOT wiring.*

- **Phase 38: Transactional Outbox (Triple-Module)** [DONE] 👉 See [`38_TRANSACTIONAL_OUTBOX.md`](./docs/features/38_TRANSACTIONAL_OUTBOX.md)  
  *Goal: Provide zero-reflection transactional outbox persistence (`Outbox`, `OutboxEvent`, `OutboxDispatcher`, `OutboxRelay`, `OutboxStats`, `OutboxHealthCheck`) built on `Database` ambient transactions + `Scheduler` with `FOR UPDATE SKIP LOCKED` leasing, exponential backoff, `DEAD_LETTER` tracking, and compile-time `@OutboxRelay` / `@OutboxHandler` Java 25 `switch` codegen.*

- **Phase 39: HTTP Compression & ETag Conditional Caching** [DONE] 👉 See [`39_HTTP_COMPRESSION_AND_CONDITIONAL_CACHING.md`](./docs/features/39_HTTP_COMPRESSION_AND_CONDITIONAL_CACHING.md)  
  *Goal: Provide zero-reflection HTTP response compression (`CompressionFilter` for `gzip`/`deflate` with byte thresholds, `Vary: Accept-Encoding`, and SSE pass-through), `CacheControl` & RFC 9110 `Etag` / `ConditionalGetFilter` (`304 Not Modified`), compile-time `@Compress` / `@CacheControl` AOT wiring, and OpenAPI 3.1 `If-None-Match` / `304` integration.*

- **Phase 40: Distributed Locking (Triple-Module)** [DONE] 👉 See [`40_DISTRIBUTED_LOCKING.md`](./docs/features/40_DISTRIBUTED_LOCKING.md)  
  *Goal: Provide zero-reflection distributed lease locking (`LockManager`, `LockLease`, `LockBusyException`, `InMemoryLockManager`, optional `JdbcLockManager`, optional `LockHealthCheck`) with monotonic fencing tokens, virtual-thread polling, auto-renewal, compile-time `@DistributedLock` / `BusyPolicy` (`<Owner>_Locked`) codegen, and `@Scheduled` + `@DistributedLock` coordination.*

- **Phase 41: Virtual-Thread WebSockets (Triple-Module)** [DONE] 👉 See [`41_WEBSOCKETS.md`](./docs/features/41_WEBSOCKETS.md)  
  *Goal: Provide a library-agnostic virtual-thread WebSocket stack (`WebSockets`, `WebSocketSession`, `WebSocketEndpoint`, `WebSocketRooms`, `WebSocketCloseReason`, `WebSocketHandshake`, `WebSocketUpgradeHandler`, optional `WebSocketSecurity`) with `TraceContext`/`SecurityContext` `ScopedValue` propagation, `maxFrameBytes`/`idleTimeout` enforcement, and compile-time `@WebSocket` / `@OnOpen` / `@OnMessage` / `@OnClose` / `@OnError` codegen.*

- **Phase 42: Zero-Reflection Messaging & Kafka Bridge (Triple-Module)** [DONE] 👉 See [`42_MESSAGING_AND_KAFKA.md`](./docs/features/42_MESSAGING_AND_KAFKA.md)  
  *Goal: Provide broker-agnostic zero-reflection messaging (`Message`, `MessagePublisher`, `MessageHandler`, `MessagingConfig`, `InMemoryMessageBus`, optional `KafkaMessagePublisher`/`KafkaMessageConsumer`, `OutboxMessageBridge`, `MessagingHealthCheck`) with `TraceContext` `ScopedValue` propagation, virtual-thread consumer loops, and compile-time `@MessageListener` AOT wiring.*

- **Phase 43: Showcase Examples & Documentation Refresh** [DONE] 👉 See [`43_SHOWCASE_AND_DOCS_REFRESH.md`](./docs/features/43_SHOWCASE_AND_DOCS_REFRESH.md)  
  *Goal: Upgrade `kestrel-aot-example` and `kestrel-example` into full-stack reference microservices exercising the entire Phase 1–42 ecosystem (Cache, Compression, ETag/Cache-Control, Rate Limiting, Idempotency, Transactional Outbox + Messaging, Distributed Locking + Scheduling, WebSockets, and JSON Observability) with live integration tests, and refresh `README.md` and `docs/design.md` for the 71-module architecture and Java 25 Project Leyden usage.*

- **Phase 44: Concurrency, Security & Lifecycle Hardening** [DONE] 👉 See [`44_CONCURRENCY_SECURITY_AND_LIFECYCLE_HARDENING.md`](./docs/features/44_CONCURRENCY_SECURITY_AND_LIFECYCLE_HARDENING.md)  
  *Goal: Fix all High/Medium concurrency races, memory leaks, DoS vectors, and lifecycle error-handling gaps across `kestrel-core` (`VirtualSubtask`, `TaskScope`, `SseEmitter`, `CapturingResponseWrapper`, `HelidonKestrel`, `RouterTree`, `AccessLogFilter`) and `kestrel-features-*` (`CircuitBreaker`, `JdbcLockManager`, `Scheduler`, `WebSocketRooms`/`HelidonWebSocketListener`, `JwtJsonParser`/`JwksKeySource`, `OutboxRelay`, `RateLimiter`, `IdempotencyFilter`, `DynamicConfigBuilder`, `Database`, `ValidationContext`, `Messaging`) with regression tests.*

- **Phase 45: Cross-Module Reuse, Hot-Path Performance & ArchUnit Hardening [DONE]** 👉 See [`45_CROSS_MODULE_REUSE_HOT_PATH_AND_ARCHUNIT.md`](./docs/features/45_CROSS_MODULE_REUSE_HOT_PATH_AND_ARCHUNIT.md)  
  *Goal: Consolidate `KestrelResponse` defaults, public `CapturingResponse`, `RoutePathMatcher`/`RequestScope`, `TraceContext` header helpers, shared RFC 8259 JSON parser/escaper, `ProblemDetail` 413/429/503 factories, and `SqlIdentifiers`; eliminate hot-path contention/allocations (`Cache`, `RateLimiter`, `InMemoryIdempotencyStore`, `Etag`, `CompressionFilter`, `MultipartParser`, `FilterChainImpl`, `JsonCodec`, `TaskScopeRunner`); and convert `kestrel-architecture-tests` to dynamic/negated ArchUnit rules.*

- **Phase 46: AOT Composition, Deterministic Ordering & Shared Processor Support [DONE]** 👉 See [`46_AOT_COMPOSITION_AND_SHARED_SUPPORT.md`](./docs/features/46_AOT_COMPOSITION_AND_SHARED_SUPPORT.md)  
  *Goal: Enforce deterministic AOT extension, HTTP filter (`AccessLogFilter` outermost -> security -> compression -> conditional-get -> user filters), and route-guard ordering (`@Authenticated`/`@RateLimit` -> `@Idempotent` -> `@Bulkhead` -> `@Multipart` -> `@Valid`), resolve `@Compress`/`@CacheControl`/`MediaProcessor`/`@Valid List<T>`/`AvajeJsonImports` edge cases, and extract `io.kestrel.aot.support` + `@Generated` multi-round hygiene in `kestrel-aot-core`.*

- **Phase 47: Pre-1.0.0 Security, Concurrency & API Freeze Hardening** 👉 See [`47_PRE_1_0_HARDENING_AND_API_FREEZE.md`](./docs/features/47_PRE_1_0_HARDENING_AND_API_FREEZE.md)  
  *Goal: Resolve all remaining High/Medium security, DoS (JSON nesting depth, unbounded filter/HTTP client buffering, JWT `crit`/type checks, WebSocket CSWSH/frame length, `X-Trace-Id`, `SqlGuard`, `X-Forwarded-For`), virtual-thread deadlock (`SseEmitter`, `HelidonWebSocketSession`, `TaskScope`), PostgreSQL/data-integrity (`IdempotencyFilter` NUL byte, `DatabaseMigrations`, `JdbcLockManager`, `OutboxRelay`, `KafkaMessageConsumer`), AOT codegen/SPI (`IdempotencyFilter` hoisting, `RouteGuardGenerator` chaining, param collisions), and 1.0 API/split-package traps (`io.kestrel.aot`, multi-value `Response` headers, `@NullMarked`) before tagging `1.0.0`.*

- **Phase 48: 1.0.0 Release Readiness & Maven Central Packaging** 👉 See [`48_RELEASE_1_0_READINESS.md`](./docs/features/48_RELEASE_1_0_READINESS.md)  
  *Goal: Complete public API Javadoc & `@NullMarked` audit across all publishable modules, configure Maven Central POM metadata and `-Prelease` profile (`sources.jar`, `javadoc.jar`, reproducible `outputTimestamp`, optional GPG signing) on root `pom.xml` and `kestrel-bom/pom.xml`, and pass `./mvnw -o clean verify -Prelease`, ArchUnit, and Pitest mutation gates.*

### Post-1.0.0 Roadmap
- Planned `1.1.0`–`1.3.0+` features (tooling, OpenAPI contract testing, Redis/Valkey, `LISTEN/NOTIFY` outbox, gRPC, AsyncAPI) and explicit non-goals are tracked in [`docs/ROADMAP.md`](./docs/ROADMAP.md).
