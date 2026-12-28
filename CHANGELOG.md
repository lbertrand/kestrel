# Changelog

All notable changes to the Kestrel Framework are documented in this file.

## [1.0.2] - 2026-12-28

### Security & Dependencies
- Bumped `org.apache.kafka:kafka-clients` to `4.4.0` in root `pom.xml` and `examples/order-platform/pom.xml` (`CVE-2026-110985`, `CVE-2026-111108`, `CVE-2026-111115`).

### Build
- Adopted Maven CI-friendly `${revision}` versioning with `flatten-maven-plugin` (`#2`).

## [1.0.1] - 2026-12-14

### Security & Dependencies
- Bumped `com.google.guava:guava` to `33.7.2-jre` (`CVE-2026-102554`, test scope).
- Bumped `org.postgresql:postgresql` to `42.7.12` (`CVE-2025-49146`, `CVE-2026-42198`, `CVE-2026-54291`, `examples/order-platform`).

### CI & Release Automation
- Fixed `GITHUB_ACTOR` / `GITHUB_TOKEN` authentication in `publish-packages.yml` for automatic GitHub Packages publishing on release.
- Split `pages.yml` into a two-job `build` → `deploy` workflow using Node 24 actions with automatic deployments on `site/**` changes.
- Added `publish-packages.yml` to `ci.yml` `paths-ignore`.
- Moved Pitest `mutation-testing` shards to `pull_request` (and `workflow_dispatch`) so PRs must pass mutation coverage before merging to `main`.

## [1.0.0] - 2026-12-14

First GA release of **Kestrel**, an opinionated Java 25 virtual-thread-native web & microservice framework with zero runtime reflection across both Programmatic and AOT modes.

### Platform & Architecture
- **Java 25 LTS** (`records`, pattern-matching `switch`, finalized `ScopedValue`, JEP 491 virtual-thread synchronization, `-XX:+UseCompactObjectHeaders`, Project Leyden AOT Cache).
- **Helidon `4.5.7` LTS (Níma SE)** HTTP/WebSocket runtime and **Avaje JsonB `3.16`** compile-time JSON codecs, strictly encapsulated behind Kestrel's facade.
- **71-module Triple-Module architecture**: symmetric `-api` metadata, compile-time AOT processor, and programmatic runtime modules enforced by ArchUnit, JSpecify `@NullMarked` + NullAway, Error Prone, Spotless, Checkstyle, JaCoCo, and Pitest.
- **Distribution coordinates**: `io.kestrel:kestrel-bom`, `io.kestrel:kestrel-aot-processors`, `io.kestrel:kestrel-starter-web`, and `io.kestrel:kestrel-starter-aot-web`.

### Core & AOT Highlights
- Zero-reflection HTTP routing (`@Path`, `@Get`, `@Post`, `@Put`, `@Delete`, `@Patch`, `@PathParam`, `@QueryParam`, `@HeaderParam`, `@CookieParam`, `@Body`, `Response<T>`), compile-time route conflict validation, and ordered `@Filter` wiring.
- Automatic RFC 9457 `ProblemDetail` fallback (`ProblemDetailMapper.defaults()`) with global & controller-scoped `@ExceptionHandler` dispatch.
- `TCP_NODELAY` and 64 KiB buffered `Content-Length` response sending (with transparent streaming spill for larger payloads).
- Compile-time flat DI (`@Singleton`, `@Factory`, `@Bean`, `@Inject`, `@Named`) and reverse-order `LifecycleComponent` / `AutoCloseable` shutdown.
- `ScopedValue` request `TraceContext`, structured JSON logging (`KestrelLogging`, `AccessLogFilter`), zero-preview `TaskScope` structured concurrency, `Bulkhead` (`@Bulkhead`), `PageRequest`/`Page`/`CursorPage` (`@Pagination`), virtual-thread SSE (`SseEmitter`, `@Sse`), bounded RFC 7578 multipart uploads (`@Multipart`/`@Part`), HTTP compression (`@Compress`), and ETag conditional caching (`@CacheControl`).

### Feature Ecosystem
- **Data & Mapping**: Virtual-thread JDBC `Database` (HikariCP, primary/reader pool routing, `ScopedValue` ambient transactions, `DatabaseMigrations` / `@Migrations`, `@Repository` / `@RowMapped` / `CrudRepository`), `@Mapper` / `RecordMapper`.
- **Resilience & Security**: Declarative outbound `@HttpClient` (`@Retry`, `@CircuitBreaker`, `@Timeout`, `@Bulkhead`), JWT/JWKS + RBAC (`@Authenticated`, `@RolesAllowed`, `@RequiresPermission`), bounded singleflight `Cache` (`@CacheSpec`), CAS token-bucket `RateLimiter` (`@RateLimit`), `IdempotencyFilter` (`@Idempotent`), `LockManager` (`@DistributedLock`), `Scheduler` (`@Scheduled`), transactional `Outbox` (`@OutboxRelay`, `@OutboxHandler`).
- **Messaging, Streaming & Docs**: Virtual-thread `WebSockets` (`@WebSocket`, `WebSocketRooms`), `MessagePublisher`/`KafkaMessageConsumer` (`@MessageListener`), compile-time OpenAPI 3.1 (`@OpenApi` + Scalar/Swagger UI), `Observability` (`/observe/health*`, `/observe/metrics`), `DynamicConfig` (`@ConfigPrefix`, `ConfigRef<T>`), `StaticFiles`, `Validator<T>` (`@Valid`), and `KestrelTest` / `@KestrelAotTest` (`@MockBean`).

### Verified Benchmarks (`examples/order-platform/`)
- **0 `jdk.VirtualThreadPinned` events** across all 3 services under sustained load and 60 concurrent WebSocket/SSE streams.
- **~120–150 ms** cold startup and **64–71 MB** idle RSS.
- **24.7k–29.0k req/s** (`~0.8 ms` p50) locally; **7.8k–9.2k req/s** (`~1.8–2.0 ms` p50) and **3.6k req/s** live PostgreSQL reads on constrained `1 CPU` / `-Xmx256m` Docker Compose containers with PostgreSQL 17 and Redpanda.
