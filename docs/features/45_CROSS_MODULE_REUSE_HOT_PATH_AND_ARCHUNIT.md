# Phase 45: Cross-Module Reuse, Hot-Path Performance & ArchUnit Hardening

## 1. Vision

Across Phases 1–43, individual modules independently implemented response wrappers, path matchers, `TraceContext` propagation, RFC 8259 JSON parsers/escapers, SQL identifier validators, and bounded-map eviction loops—while newer packages in Phases 35–43 slipped past hardcoded ArchUnit package lists.

Phase 45 consolidates duplicated runtime utilities into shared zero-reflection primitives in `kestrel-core` and `kestrel-features-jdbc`, eliminates hot-path lock contention and per-request allocations, and converts `kestrel-architecture-tests` to dynamic/negated ArchUnit rules so architectural guardrails cannot silently drift.

---

## 2. Technical Rationale

1. **Zero-Reflection Code Reuse & Bug Elimination**: Consolidating divergent copies (e.g., `CapturingResponseWrapper` vs. `CapturingKestrelResponse`, `RoutePathMatcher` trailing-slash divergence, 7 `TraceContext` header propagation copies, 6 SQL table-name validators including `JdbcIdempotencyStore` allowing leading digits, and 2 RFC 8259 JSON parsers) fixes subtle inconsistencies once and removes hundreds of lines of duplicated code while preserving Triple-Module isolation.
2. **Hot-Path Throughput & Memory Efficiency**: Removing global `evictionLock` contention from `Cache` reads, replacing $O(N^2)$ eviction scans in `RateLimiter` / `InMemoryIdempotencyStore` and unbounded growth in `InMemoryLockManager` / `InMemoryMessageBus`, cloning a prototype `MessageDigest` in `Etag`, streaming compression with early pass-through, eliminating triple `byte[]` copies in `MultipartParser`, reusing `FilterChainImpl`, and caching `JsonCodec.of(Class)` via `ClassValue` substantially reduces GC pressure under virtual-thread load.
3. **Self-Maintaining ArchUnit Enforcement**: 21 production packages from Phases 35–43 were omitted from `NullSafetyAndHygieneArchTest`, 10 from `FacadeIntegrityArchTest`, 7 from `ZeroReflectionArchTest`, and ~15 immutable types from `ThreadSafetyAndVirtualThreadArchTest`. Switching to negated/dynamic ArchUnit predicates guarantees 100% coverage for all current and future modules.

---

## 3. Specification

### 3.1 Shared Zero-Reflection Core & Feature Primitives
* **`KestrelResponse` Defaults & Public `CapturingResponse` (`kestrel-core`)**:
  * Convert the 12 convenience methods (`ok`, `created`, `noContent`, `notFound`, `badRequest`, etc.) on `KestrelResponse` into `default` methods delegating to `status`/`header`/`send`.
  * Promote and harden `CapturingResponseWrapper` into a public `final` utility (`io.kestrel.http.CapturingResponse`) featuring an `ExposedByteArrayOutputStream`, multi-value case-insensitive header storage, optional `maxResponseBodyBytes` cap, and SSE/pass-through support; reuse it in `IdempotencyFilter` and delete `CapturingKestrelResponse`.
* **Unified `RoutePathMatcher` / `RequestScope` (`kestrel-core`)**:
  * Promote `RoutePathMatcher` (or `RequestScope`) to public API in `io.kestrel.http` with consistent `/*` and trailing-`/` normalization and zero-allocation segment/prefix matching.
  * Reuse across `KestrelFilter`, `AccessLogFilter`, `CompressionFilter`, `ConditionalGetFilter`, and `IdempotencyFilter` (fixing the trailing-slash bug in `RoutePathMatcher`).
* **Unified `TraceContext` Header Propagation (`kestrel-core`)**:
  * Add `TraceContext.fromHeaders(Function<String, @Nullable String>)` (`traceparent` -> `X-Trace-Id` -> `TraceContext.create()`) and `TraceContext.injectIfPresent(Predicate<String>, BiConsumer<String, String>)`.
  * Replace all 7 duplicated inbound/outbound propagation sites (`HelidonKestrelHandlerAdapter`, `HttpClientRequest`, `KafkaMessagePublisher`, `KafkaMessageConsumer`, `HelidonWebSocketListener`, `InMemoryMessageBus`—fixing case-sensitive header lookup—and `ScheduledTaskState`).
* **Shared RFC 8259 JSON Parser & Escaper (`kestrel-core`)**:
  * Consolidate `ProblemDetailJsonParser` and `JwtJsonParser` into one strict, depth-bounded zero-reflection JSON parser helper in `kestrel-core`.
  * Consolidate the 3 JSON string escapers (`ProblemDetailCodec`, `JsonLogFormatter`, `OpenApiJsonRenderer`) onto one nibble-table escaper.
* **`ProblemDetail` Factories & Parameter Conversion (`kestrel-core`)**:
  * Add `ProblemDetail.payloadTooLarge(413)`, `tooManyRequests(429)`, and `serviceUnavailable(503)` plus `HttpHeaderNames.WWW_AUTHENTICATE`; deduplicate `ProblemDetailMapper` / `HelidonKestrelHandlerAdapter` mappings and standardize `422` titles across `IdempotencyFilter` and `RateLimiter`.
  * Route `HelidonKestrelRequest.pathParam(name, type)` and `queryParam(name, type)` through `RequestValueConverter.convert(...)` for uniform zero-reflection semantics.
* **Unified `SqlIdentifiers` (`kestrel-features-jdbc`)**:
  * Add `public final class SqlIdentifiers` (`validateIdentifier`, `validateTableName`) in `io.kestrel.jdbc` and replace the 6 divergent validators across `DatabaseMigrations`, `MigrationFileParser`, `OutboxSchema`, `OutboxAotExtension`, `JdbcLockManager`, and `JdbcIdempotencyStore` (fixing `^[A-Za-z0-9_]+$` digit-leading bug) plus `@Table` validation in `RepositoryAotExtension`.

### 3.2 Hot-Path Performance & Allocation Elimination
* **`Cache` (`kestrel-features-cache`)**: Remove `evictionLock.tryLock()` and `LinkedHashMap` updates from hot-path `get()`/`getIfPresent()`; track per-entry `volatile long lastAccessNanos` with sampled eviction on `put()`, purge expired entries accurately without miscounting `evictions`, and fence `invalidate`/`invalidateAll`/`close` against in-flight singleflight loads via an epoch counter.
* **Bounded Eviction (`RateLimiter`, `InMemoryIdempotencyStore`, `InMemoryLockManager`, `InMemoryMessageBus`)**: Replace $O(N^2)$ global-lock eviction scans with $O(1)$ / sampled batch eviction, add expired-lease pruning in `InMemoryLockManager`, and bound/opt-in message history in `InMemoryMessageBus`.
* **`Etag` & `CompressionFilter` (`kestrel-core`)**:
  * Clone a static prototype `MessageDigest` (`SHA-256`) instead of calling `MessageDigest.getInstance("SHA-256")` per GET, add `fromBytes(byte[], int, int)`, and scan `If-None-Match` / `Accept-Encoding` without `String.split`.
  * Stream compressed responses directly, enable immediate pass-through in `CompressionFilter` for non-compressible `Content-Type`s, and weaken strong `ETag`s (`W/"..."`) when compressing per RFC 9110 §8.8.3.3.
* **`MultipartParser` / `MultipartPart` (`kestrel-core`)**: Use an exposed buffer in `readBounded`, drop the redundant `.clone()` in the package-private `MultipartPart` constructor, and replace naive $O(N \cdot M)$ `indexOf` with Boyer-Moore-Horspool scanning on RFC 2046 delimiters.
* **Request Pipeline & Core Micro-Optimizations**:
  * Reuse a single `FilterChainImpl` instance per request in `HelidonKestrelHandlerAdapter`.
  * Share a unified `HelidonHeaders` lookup table across `HelidonKestrelRequest` and `HelidonKestrelResponse` covering all `HttpHeaderNames`.
  * Precompute `IncludedHeader` sensitivity flags in `AccessLogFilter`.
  * Use a fixed `Math.min(maxConcurrency, items.size())` worker pool in `TaskScopeRunner.runMapAll` and cache `ScopedValue.Carrier` in `ScopedBindings`.
  * Cache `JsonCodec.of(Class<T>)` in `kestrel-media-json` via `ClassValue`.
  * Optimize `DefaultConfig.toEnvKey` (single-pass conversion) and `TraceContext.toLogContext` (direct `Map.of`).

### 3.3 Dynamic ArchUnit Hardening (`kestrel-architecture-tests`)
* **`NullSafetyAndHygieneArchTest`**: Derive `@NullMarked` scope dynamically from `PRODUCTION_CLASSES` (excluding `example`/`perf`), closing all 21 unchecked packages from Phases 35–43.
* **`FacadeIntegrityArchTest`**: Use negated package exclusions for library-agnostic runtime and AOT-API checks (closing 10 unchecked packages) and extend `isLeakedType()` to reject `com.zaxxer.hikari.` and `org.apache.kafka.` in public API signatures.
* **`ZeroReflectionArchTest`**: Invert `ServiceLoader` prohibition to cover all runtime `io.kestrel..` packages outside bootstrap, `aot`, `testing`, and `example` (closing 7 unchecked packages).
* **`ThreadSafetyAndVirtualThreadArchTest`**: Update immutability rules to cover all `Cache*`, `Lock*`, `Outbox*`, `HealthCheck`, and `http` value/filter types; deduplicate root POM XML parsing between `ModuleSymmetryArchTest` and `PackagingAndBomArchTest`.

---

## 4. Implementation Plan

1. Promote `KestrelResponse` defaults, `CapturingResponse`, `RoutePathMatcher`/`RequestScope`, `TraceContext` header helpers, shared RFC 8259 JSON parser/escaper, `ProblemDetail` factories, and `RequestValueConverter` wiring in `kestrel-core`.
2. Apply hot-path optimizations in `kestrel-core` (`Etag`, `CompressionFilter`, `MultipartParser`, `FilterChainImpl`, `HelidonHeaders`, `AccessLogFilter`, `TaskScopeRunner`, `ScopedBindings`, `DefaultConfig`), `kestrel-media-json` (`JsonCodec` `ClassValue`), and feature modules (`Cache`, `RateLimiter`, `InMemoryIdempotencyStore`, `SqlIdentifiers`).
3. Convert `kestrel-architecture-tests` to dynamic/negated ArchUnit rules and add JMH/regression tests for the unified utilities and hot-path improvements.
4. Run Spotless, Checkstyle, Error Prone/NullAway, and full 71-module `./mvnw -o clean verify`.
