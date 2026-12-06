# Phase 47: Pre-1.0.0 Security, Concurrency & API Freeze Hardening

## 1. Vision

Before freezing Kestrel's `1.0.0` public API and publishing to Maven Central, every remaining binary-compatibility trap, security/DoS vector, virtual-thread deadlock, PostgreSQL/data-integrity edge case, and AOT codegen collision uncovered by our pre-1.0.0 whole-repository audit must be resolved cleanly and locked in with regression tests.

Phase 47 eliminates all High/Medium pre-release findings across `kestrel-core`, `kestrel-media-json`, `kestrel-features-*`, `kestrel-aot-*`, and `kestrel-testing` / `kestrel-aot-testing`.

---

## 2. Technical Rationale

1. **Pre-1.0 API & JPMS Binary-Compatibility Traps**: `io.kestrel.aot` is currently a split package between `kestrel-aot-core-api` and `kestrel-aot-core` (with `kestrel-aot-core` missing `@NullMarked`), `Response<T>.headers()` is a single-value case-sensitive `Map<String, String>` paired with `HelidonKestrelResponse.header()` overwriting prior headers (dropping multi-value `Set-Cookie`/`Vary`), `RouteGuardGenerator.generateRouteWrapper` hardcodes inner lambda variable names across multi-wrapper routes, and `ServerConfig` / `HelidonKestrel*` constructors / `CapturingResponse.rawBodyBuffer()` leak internal or mutable types. Fixing these after `1.0.0` would require breaking changes.
2. **Security & DoS Hardening**: Avaje JsonB `3.16` `JParser.skipArray()`/`skipObject()` recurses without a depth limit (`StackOverflowError` DoS on unknown nested JSON), `CompressionFilter` / `ConditionalGetFilter` / `IdempotencyFilter` / `ResilientHttpExecutor` buffer unbounded payloads in heap, `KestrelHttpClient` follows cross-origin redirects with `Authorization`/`Cookie` by default, `JwtAuthenticator` ignores `crit` and non-numeric `exp`/`nbf`, `WebSockets` lacks `Origin` validation (CSWSH) and protocol-level `maxFrameLength` wiring, `RateLimiter` reads leftmost `X-Forwarded-For` and evicts active throttled buckets, `TraceContext` interpolates untrusted `X-Trace-Id` into outbound `traceparent` and logs, and `SqlGuard` is bypassed by comments, multiline `DISTINCT`, `UNION`, and `DISTINCT ON`.
3. **Virtual-Thread Deadlocks & Production Data Integrity**: `SseEmitter.close()` and `HelidonWebSocketSession.close()` block on `writeLock`/`sendLock` held by stalled socket writes; `IdempotencyFilter` embeds a NUL (`\0`) byte in scoped keys (breaking PostgreSQL UTF-8 on every authenticated `@Idempotent` route) and `JdbcIdempotencyStore.claim()` throws 500 on concurrent races; `DatabaseMigrations` deadlocks on pool size 1 and races on PostgreSQL `CREATE TABLE IF NOT EXISTS`; `JdbcLockManager` poisons outer ambient transactions on lock contention; `OutboxRelay` can duplicate-dispatch after mid-batch lease expiry; `KafkaMessageConsumer` drops exception stack traces in `System.Logger`; and `TaskScope.fork()` / `HelidonKestrel.start()/stop()` have lifecycle races.
4. **AOT Codegen Soundness & Performance**: `IdempotencyRouteGuardGenerator` allocates `IdempotencyFilter` on every HTTP request; `HttpCachingAotExtension` emits literal `.forPathPrefix` on parameterized `@Path` templates and drops global `@Compress` on non-`@Path` routes when overridden; unprefixed parameter names (`req`, `response`, `operations`, `result`, `item`, `delegate`) collide with generated locals; and `KestrelAotTestExtension` ignores non-static `@MockBean` under `@TestInstance(PER_CLASS)`.

---

## 3. Specification

### 3.1 Batch 1 — Core Runtime, JSON Safety & 1.0 API Freeze (`kestrel-core`, `kestrel-media-json`)
* **Multi-Value Headers & `Response<T>` API**:
  * Update `HelidonKestrelResponse.header(name, value)` to append (`headers().add(...)`) instead of overwriting.
  * Support multi-value headers and case-insensitive `hasHeader(String)` lookup in `Response<T>` (and consider a typed `Cookie` builder with `Secure`/`HttpOnly`/`SameSite`).
  * Ensure `HelidonKestrelRequest.queryParams(name)` checks `query.contains(name)` and returns immutable `List.copyOf(...)` or `List.of()` (never throwing `NoSuchElementException` or leaking `LinkedList`).
* **Trace Safety, Access Logging & Error Mapping**:
  * Validate `TraceContext.fromTraceId` / `TraceContext` constructor to safe ASCII tokens (`[A-Za-z0-9._-]{1,64}`), falling back to `TraceContext.create()`; emit `traceparent` only with valid W3C 32-hex IDs.
  * Sanitize all control characters (`< 0x20`, `0x7F`) and whitespace in `AccessLogFilter` fields (`method`, `path`, `traceId`, included headers), and ensure downstream filter 4xx exceptions are mapped before `AccessLogFilter` records `status` (no false `status=500 ERROR`).
  * Separate request-decoding exceptions from response-writing/compression `MediaMappingException`s in `ProblemDetailMapper` and avoid exposing raw `IllegalArgumentException`/`NoSuchElementException` messages by default.
  * Cap `ProblemDetailCodec.read(...)` bytes, bound `ProblemDetailCodec.write(...)` extension depth/cycles, and deep-copy `List`/`Map` extensions in `ProblemDetail`.
* **Filter Buffering, `CompressionFilter`, `ConditionalGetFilter` & `MultipartParser`**:
  * Add a configurable `maxCaptureBytes` spillover/pass-through threshold to `CapturingResponse.wrapping(...)` used by `CompressionFilter` and `ConditionalGetFilter`.
  * Preserve all multi-value `Vary` headers in `CompressionFilter` (`Vary: Origin` + `Accept-Encoding` + `Vary: *`), skip `206` and `Cache-Control: no-transform`, and validate finite `q ∈ [0.0, 1.0]`.
  * Strip `Content-Encoding` on `304` in `ConditionalGetFilter`, fix `Etag` quote/RFC 9110 `etagc` parsing (`validateTag` and `tryParse`), and encapsulate `CapturingResponse.rawBodyBuffer()`.
  * Enforce `maxTotalBytes <= Integer.MAX_VALUE - 8`, RFC 2046 boundary rules, header size cap, quoted `;` parsing, and reduced peak heap copies in `MultipartParser`.
* **Virtual-Thread Concurrency & Lifecycle**:
  * Fix `SseEmitter.close()` so it closes the underlying stream immediately without blocking on `writeLock`; make `ExposedByteArrayOutputStream` extend `OutputStream` directly without `synchronized` writes.
  * Create/bind the virtual thread inside `lock` in `TaskScope.fork()` (and decrement `inFlight` on `start()` failure), lock `TaskScope.inherit()`, and return `Collections.unmodifiableList(Arrays.asList(results))` in `TaskScopeRunner.runMapAll()`.
  * Serialize `HelidonKestrel.start()` / `stop()` with a `ReentrantLock`, pass `.shutdownHook(false)` to Helidon `WebServerConfig` so Kestrel owns the single shutdown hook, forward `shutdownTimeout`, and call `closeConfigQuietly()` on startup failure.
  * Reuse static/dynamic segment logic in `RouterTree.merge()`, use `LinkedHashMap` for `RouterNode.staticChildren`, and deep-copy merged nodes.
* **JSON DoS Protection (`kestrel-media-json`)**:
  * Add configurable `maxPayloadBytes` and a streaming bracket/brace nesting-depth guard in `JsonCodec.read` (preventing Avaje `JParser` `StackOverflowError` on deeply nested unknown JSON) plus cached `JsonCodec.of(Type)`.
* **1.0 Public API Cleanup**:
  * Delete unused `ServerConfig`; narrow `HelidonKestrel`, `HelidonKestrelRequest`, and `HelidonKestrelResponse` constructors to package-private; add `@Nullable` to `KestrelApplication.createApp`, `ResultHandler.handle`, `TraceContext.fromTraceparent`/`fromTraceId`; add missing `Objects.requireNonNull` / bounds checks in `KestrelBuilder`, `Router`, `Response`, `Bulkhead`, and `TaskScope`.

### 3.2 Batch 2 — Security & Edge Features Hardening
* **`kestrel-features-http-client`**: Default `followRedirects` to `false`; implement manual bounded redirects stripping `Authorization`, `Proxy-Authorization`, and `Cookie` on cross-origin hops; enforce `maxResponseBodyBytes` via streaming `BodyHandlers.ofInputStream()`; reject `.` / `..` in `pathParam`; guard `baseUrl` against absolute URL overrides; apply jitter to `Retry-After`; stop retrying `IllegalArgumentException`; use case-insensitive header overrides.
* **`kestrel-features-security`**: Reject JWT `"crit"` header; reject non-numeric/overflowed `exp`/`nbf` and require `exp` by default (with explicit opt-out); add `JwksKeySource` failure backoff cooldown, `maxResponseBodyBytes`, max parsed key count, JWK `alg`/RSA `>= 2048`-bit validation, and separate `kid`-less key storage; return generic default 401/403 client messages while logging causes server-side; fix `PermissionMatcher` multi-segment wildcard consistency.
* **`kestrel-features-websocket`**: Add `allowedOrigins(...)` / `allowAllOrigins()` wired to Helidon `WsConfig`; wire `WsConfig.maxFrameLength` from `WebSockets.maxFrameBytes`; provide fail-closed `WebSocketSecurity.requireAuthenticated(...)`; fix `HelidonWebSocketSession.close()` deadlock and slow-consumer blocking in `WebSocketRooms.broadcastText`; call `markClosed()` in `onError`; initialize session via `AtomicReference.compareAndSet`; synchronize per-session `join`/`leaveAll` transitions.
* **`kestrel-features-rate-limit`**: Replace/pair `trustForwardedFor` with `trustedProxyHops(int)` reading right-to-left; enforce hard `maxTrackedKeys` cap using an overflow fallback bucket without evicting active throttled buckets; cap/hash oversized partition keys.
* **`kestrel-features-idempotency`**: Replace NUL (`\0`) scoped-key separator with PostgreSQL-safe ASCII/hashed framing; validate `Idempotency-Key` length (`<= 255`) and printable ASCII (HTTP 400 on violation); bound `maxResponseBodyBytes`; strip `Set-Cookie`, `WWW-Authenticate`, `Proxy-Authenticate`, `Authorization`, `Date`, `X-Trace-Id`, and `X-RateLimit-*` on store/replay; add bounded retry loop in `JdbcIdempotencyStore.claim()`; add `Builder.keyScopeExtractor(...)`; fix `InMemoryIdempotencyStore` concurrency/eviction; avoid `abandon` after side effects on `store.complete()` failure.
* **`kestrel-features-cors` & `kestrel-features-static-files`**: Emit `Vary: Origin` on all responses when `!allowAllOrigins` (merged cleanly with `CompressionFilter`); disallow `allowCredentials(true)` with default wildcard `allowedHeaders` (or validate `tchar` tokens); reject `.`, `..`, `//`, `\` in `StaticFiles` `location`/`context`; emit `X-Content-Type-Options: nosniff` by default.

### 3.3 Batch 3 — Data, Infrastructure & Messaging Hardening
* **`kestrel-features-jdbc`**:
  * `DatabaseMigrations`: handle PostgreSQL concurrent `CREATE TABLE IF NOT EXISTS` (`23505`), assert lock row `id = 1` exists in `acquireLockConnection`, prevent pool-size-1 self-deadlock.
  * `SqlGuard`: fix comment token reset (`SELECT * /* c */ FROM`), multiline `DISTINCT`/`ALL` whitespace, `UNION`/`INTERSECT`/`EXCEPT` multi-SELECTs, and `DISTINCT ON (...)`.
  * `Database` & `JdbcTransaction`: track `onReaderPool` separately from `readOnly` in `ActiveTx`, guard/commit `autoCommit(false)` standalone writes, call `setReadOnly` before `setAutoCommit(false)`.
* **`kestrel-features-locks`**: Execute `JdbcLockManager` SQL outside ambient `TransactionContext` (independent connection); wire `autoRenew(true)` into `tryWithLock` / `tryWithLockVoid`; log/notify on lost lease and bound `renewer.join(timeout)` in `LockManagerSupport`; wrap `activeLockCount()` in `LockHealthCheck`; add optional stale expired row purge.
* **`kestrel-features-outbox`**: Check `clock.millis() < leaseUntilMillis` before dispatching each item; log warnings when `markPublished`/`markRetry`/`markDeadLetter` updates 0 rows; isolate `dispatch` vs `markPublished` `try/catch`; fix `probeSkipLockedOnce` respecting `.skipLocked(false)` and concurrency; release remaining claimed rows on `stop()`.
* **`kestrel-features-messaging`**: Fix dropped exception stack traces in `KafkaMessageConsumer` (`LOGGER.log(Level.ERROR, ..., ex)`); support explicit failure policy and recover from transient poll/commit errors with backoff; check `running.get()` mid-batch and clear interrupt before `consumer.close()`; clean up partial `start()` failures; apply `enable.auto.commit=false` after user properties and require `>= 1ms` timeouts; isolate subscriber exceptions and fix async start/interrupt race in `InMemoryMessageBus`.
* **`kestrel-features-scheduling`**: Handle DST fall-back deduplication and `MAX_SEARCH_YEARS = 8` in `CronExpression`; fix `CronFieldParser` DoW `1/2`, `FRI-SUN`, and int overflow; require `>= 1ms` intervals in `TaskConfigurator`; clean up `timer` on `Scheduler.start()` failure and fix `dispatchVirtualThread` interrupt race.
* **`kestrel-features-cache`**: Require `ttl >= 1ms`; invalidate in-flight load and check `closed` in `put()`; vary eviction sampling and retry CAS in `evictIfNeeded`; sweep expired entries periodically on writes; replace global `AtomicLong` read CAS with `System.nanoTime()`.
* **`kestrel-features-config`, `openapi`, `validation`, `observability`**: Wrap `io.helidon.config.ConfigException` in `io.kestrel.exception.ConfigException`; diff config snapshots before firing `onChange`; escape all control chars and YAML 1.1/1.2 keywords in `OpenApiYamlRenderer`; reject duplicate `(method, path)` / `statusCode` keys; emit `$ref` siblings; pin exact CDN versions + SRI (or configurable asset URLs) and escape line terminators in `OpenApiUi`; harden `Validation.isValidEmail` control-char/domain/length checks; sanitize `OutboxHealthCheck` error details.

### 3.4 Batch 4 — AOT Engine, Split-Package Resolution, Codegen & Testing
* **Split Package & NullAway**: Resolve `io.kestrel.aot` split package (move `KestrelAotExtension` to `io.kestrel.aot.api` or processor classes to `io.kestrel.aot.core`) and add `@NullMarked` `package-info.java` to `kestrel-aot-core`.
* **SPI & Per-Request Allocation**: Update `RouteGuardGenerator.generateRouteWrapper` to pass chained `(outerReq, outerRes, innerReq, innerRes)` names (`RouteLambdaCodegen` multi-wrapper composition), and allow guards to hoist `private final` fields (eliminating per-request `IdempotencyFilter.builder(...).build()` allocation in `IdempotencyRouteGuardGenerator`).
* **HTTP Caching, Validation & Codegen Hygiene**:
  * Expand parameterized `@Path("/tenants/{id}/...")` class-level `@Compress`/`@CacheControl(etag = true)` to per-route matchers and preserve global `@Compress` fallback on non-`@Path` routes.
  * Skip `@CacheControl` on `ProblemDetail`/`void` non-2xx responses and use case-insensitive `Cache-Control` header checks.
  * Prefix generated locals across `RouteParameterCodegen`, `RouteLambdaCodegen`, `MediaProcessor`, `HttpClientClassGenerator`, `RepositoryClassGenerator`, `MapperClassGenerator`, and `LocksAotExtension`.
  * Validate `@DistributedLock` durations in `ScheduledLockSupport`; key overloaded `@Bean` methods by signature; override `hasErrors()` on `RouteAnnotationExtension`, `ConfigPrefixAotExtension`, `RowMapperAotExtension`, and `BoundaryValidationAotExtension`; use `ElementSupport.enclosingSafeName` in `Repository`/`Mapper`/`Migrations`/`Outbox`; check `TypeMirror` `@Nullable`, `Response<Void>`, and `@Post` `201` in OpenAPI; handle unnamed package in `META-INF/services`; validate `@Column` with `SqlIdentifiers`; bind `var kestrelItem` in `MapperClassGenerator`.
* **Testing & Packaging**: Fix `KestrelAotTestExtension` non-static `@TestInstance(PER_CLASS)` & inherited `@MockBean` scanning; implement `AutoCloseable` on `KestrelClient` and close in JUnit extensions; fix `kestrel-aot-testing/pom.xml` `add-test-resource` and verify `kestrel-bom` dependency versions in `PackagingAndBomArchTest`.

---

## 4. Implementation Plan

1. **Batch 1**: Harden `kestrel-core` and `kestrel-media-json` + freeze 1.0 public APIs, verify with `./mvnw -o -pl kestrel-core,kestrel-media-json spotless:apply verify install -Dgpg.skip=true`.
2. **Batch 2**: Harden security/edge feature modules (`http-client`, `security`, `websocket`, `rate-limit`, `idempotency`, `cors`, `static-files`) with regression tests, verify & install.
3. **Batch 3**: Harden data/infra/messaging feature modules (`jdbc`, `locks`, `outbox`, `messaging`, `scheduling`, `cache`, `config`, `openapi`, `validation`, `observability`) with regression tests, verify & install.
4. **Batch 4**: Resolve `io.kestrel.aot` split package, `@NullMarked`, `RouteGuardGenerator` SPI/hoisting, codegen collisions, testing fixes, and `PackagingAndBomArchTest` BOM version checks; run full 71-module `./mvnw -o clean verify`.
