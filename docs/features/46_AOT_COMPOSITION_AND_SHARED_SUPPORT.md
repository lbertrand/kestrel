# Phase 46: AOT Composition, Deterministic Ordering & Shared Processor Support

## 1. Vision

Kestrel's AOT processor ecosystem spans `kestrel-aot-core-api`, `kestrel-aot-core`, `kestrel-aot-media-json`, and 18 `kestrel-aot-features-*` modules. Auditing cross-feature AOT composition revealed subtle ordering and codegen bugs when annotations are combined on the same application or controller (`@Observe` + `@Compress` + `@CacheControl` + `@Idempotent` + `@Authenticated` + `@RateLimit` + `@Bulkhead` + `@Multipart` + `@Valid`), alongside heavy boilerplate duplicated across all 20+ extensions.

Phase 46 establishes deterministic HTTP filter and route-guard composition semantics, fixes remaining AOT codegen edge cases, and extracts a shared `io.kestrel.aot.support` layer in `kestrel-aot-core`.

---

## 2. Technical Rationale

1. **Deterministic Filter & Guard Composition**: `KestrelAotProcessor` currently sorts extensions alphabetically by FQCN, placing `AccessLogFilter` (`io.kestrel.aot.features.observability.*`) *inside* `FilterAotExtension`, `HttpCachingAotExtension`, and `IdempotencyAotExtension`. Meanwhile `IdempotencyFilter` runs *outside* route security and rate-limit guards, enabling unauthenticated replay auth bypasses and 24-hour caching of `429 Too Many Requests`. Defining explicit `order()` tiers on extensions, filters, and `RouteGuardGenerator`s eliminates ordering hazards permanently.
2. **Sound Caching, Validation & Media Codegen**: Emitting `Cache-Control` before controller invocation caches `404`/`500` errors; stacking app/controller/method `@Compress` or `@CacheControl` filters double-buffers and breaks method overrides; `MediaProcessor` keying only by `type.toString()` breaks mixed `@Text`/`@Json` handlers; `@Valid List<T>` fails compilation; and `JsonAotValidationExtension` omits `Page<T>`/`CursorPage<T>`/`T[]`.
3. **Shared `io.kestrel.aot.support` & Multi-Round Hygiene**: Consolidating 12 ISO-8601 duration validators (and replacing runtime `Duration.parse(...)` with compile-time `Duration.ofMillis`/`ofSeconds` literals), 13 `AnnotationMirror` helpers, 11 route path normalizers, `BeanWiringContext.resolveOptional(String)`, `AbstractKestrelAotExtension`, `@Generated` tagging, and a processor-wide `hasErrors()` barrier cuts thousands of lines of duplicated processor code and speeds up incremental compilation.

---

## 3. Specification

### 3.1 Deterministic Extension, Filter & Guard Ordering
* **AOT SPI Enhancements (`kestrel-aot-core-api`)**:
  * Add `default int order() { return 0; }` and `default boolean hasErrors() { return false; }` to `KestrelAotExtension`.
  * Add `default int order() { return 0; }` to `RouteGuardGenerator`.
  * Add `default Optional<CodeBlock> resolveOptional(String qualifiedTypeName)` to `BeanWiringContext` (backed by O(1) map lookup in `PlanWiringContext`).
* **Canonical HTTP Filter Pipeline Precedence**:
  1. `AccessLogFilter` (`-2000`, outermost)
  2. `KestrelSecurityFilter` (`-1000`)
  3. `CompressionFilter` (`-500`)
  4. `ConditionalGetFilter` (`-400`)
  5. User `@Filter`s (configured `@Filter(order = ...)`, default `0`)
* **Canonical Route Lambda Guard Nesting**:
  1. `RouteGuardGenerator`s sorted by `(order(), className)`: Security (`-1000`) -> Rate Limit (`-500`) -> Idempotency (inside security/rate-limit)
  2. `@Bulkhead`
  3. `@Multipart`
  4. Parameter binding & `@Valid`
  5. Controller method invocation

### 3.2 Cross-Feature Composition & Codegen Fixes
* **Idempotency Composition (`kestrel-aot-features-idempotency`, `kestrel-aot-features-rate-limit`)**:
  * Move `@Idempotent` enforcement inside security and rate-limit guards (optionally namespacing keys by authenticated `Principal.subject()` when `SecurityContext.current()` is present) so unauthenticated callers cannot replay protected responses or probe keys.
  * Update `RateLimitRouteGuardGenerator` to throw `RateLimitExceededException` (handled by `RateLimiter.exceptionMapper()`) instead of silently writing `429`, and ensure `IdempotencyFilter` abandons transient `429`/`5xx` statuses.
  * Reject or cross-validate `@Idempotent` combined with `@Multipart`.
* **HTTP Caching & Compression Composition (`kestrel-aot-core`)**:
  * Resolve effective `@Compress` and `@CacheControl` configuration per route at compile time (`method > controller > app`), eliminating stacked duplicate filters, broken method overrides, and $O(N)$ global filter scans on unrelated routes.
  * Emit `Cache-Control` headers only on `2xx` responses (never on `Optional.empty()` 404 or mapped error responses).
* **Validation, Media & JSON AOT Fixes**:
  * Support `@Valid List<T>` / `@Valid Set<T>` on `@Body` parameters in `ValidationParameterGenerator`, replace `CodeBlock.toString()` string rewriting with a structured `EmitContext` violation sink, and validate `@Part` parameters in `RouteParameterCodegen`.
  * Key `MediaProcessor` and `HttpClientClassGenerator` codecs by `(typeKey, generatorClass)`, disambiguate colliding adapter field names for same-simple-name types across packages, pass originating `Element`s into `findGenerator` error diagnostics, and restrict `JsonMediaGenerator.isJsonMarker` strictly to `io.kestrel.json.Json`.
  * Update `JsonAotValidationExtension` to unwrap `io.kestrel.Page`, `io.kestrel.CursorPage`, `ArrayType` (`T[]`), and custom generic wrapper type arguments across all processing rounds.
* **Additional Codegen Edge Cases**:
  * Activate `SecurityAotExtension` when routes inject `Principal` or `Optional<Principal>` without method/class security annotations; track `hasErrors`; deduplicate class-level diagnostics; reuse already-bound `kestrelPrincipal`.
  * Replace `.toString().contains("KestrelRequest" / "KestrelResponse")` checks in `RouteParameterCodegen`, `RouteAnnotationExtension`, and `MediaProcessor` with exact FQN equality, and guard raw `Optional` parameters cleanly.
  * Reject non-zero `waitTimeout` when `@DistributedLock(onBusy = BusyPolicy.SKIP)` in `LocksAotExtension`.
  * Validate `@Body` rules (`@Get`, multiple `@Body`) in `HttpClientAotExtension`.
  * Defer `MigrationsAotExtension` manifest resource creation out of `analyze()` until validation succeeds.
  * Replace `owner#simpleName` dedup keys across all 8 extensions with `ElementSupport.methodSignatureKey(ExecutableElement)` and use enclosing-safe generated class names (`Outer_Inner_Suffix`) across all code generators.

### 3.3 Shared `io.kestrel.aot.support` Package & Processor Hygiene
* **Shared Primitives in `kestrel-aot-core` (`io.kestrel.aot.support`)**:
  * `AbstractKestrelAotExtension`: shared `processingEnv`, `requireEnv()`, `error()`, `hasErrors()`, and `hasApplication()` access without re-scanning `@Kestrel` in 8 separate extensions.
  * `DurationSupport`: unified `parsePositive`, `parsePositiveMillis`, `parseNonNegative`, and compile-time `toCodeBlock(Duration)` replacing all 12 duplicated validators and eliminating runtime `Duration.parse(...)` in generated `@Locked`, `@Scheduled`, `@CacheSpec`, `@Idempotent`, `@RateLimit`, `@OutboxRelay`, and `@WebSocket` code.
  * `AnnotationMirrors`: unified mirror lookup, repeatable mirror extraction, attribute readers, and annotation marker checks (replacing 13 copies).
  * `RouteMetadata`: unified HTTP verb resolution, `normalizeBase`, `joinPaths`, `normalizeFullPath`, and `{param}` validation (replacing 11 copies and fixing `basePath + subPath` concatenation).
  * `ElementSupport` & `MediaSupport`: signature dedup keys, enclosing-safe generated names, concrete-type/`Optional<T>` unwrapping, and deduplicated `JsonCodec<T>` hoisting for Messaging and Outbox.
* **Processor Performance & Multi-Round Hygiene (`kestrel-aot-core`)**:
  * Guard `ext.analyze(roundEnv)` with `if (!roundEnv.processingOver())`, short-circuit `JdbcBoundaryValidator` when `RowMapper` is absent, and enforce a unified `hasErrors()` barrier before final code generation.
  * Mark all generated classes with `@javax.annotation.processing.Generated("io.kestrel.aot")` so `AppHygieneAotExtension` never relies on a fragile suffix list.
  * Move non-DI adapters (`*_WebSocketEndpoint`, `*_Locked`) from `generateInitial()` to `generate()` to eliminate unnecessary extra javac rounds.
  * Deduplicate `ServiceLoader<MediaGenerator>` loading, cache well-known `TypeElement` lookups, register `getSupportedOptions()` on `AppHygieneAotExtension` and `ValidationAotExtension`, and gate verbose `NOTE` diagnostics behind `-Akestrel.aot.verbose=true`.

---

## 4. Implementation Plan

1. Extend `kestrel-aot-core-api` (`order()`, `hasErrors()`, `BeanWiringContext.resolveOptional(String)`) and introduce `io.kestrel.aot.support` (`AbstractKestrelAotExtension`, `DurationSupport`, `AnnotationMirrors`, `RouteMetadata`, `ElementSupport`, `MediaSupport`) in `kestrel-aot-core`.
2. Update `KestrelAotProcessor`, `CoreAotExtension`, `RouteAnnotationExtension`, `RouteParameterCodegen`, `MediaProcessor`, `HttpCachingAotExtension`, and `AppHygieneAotExtension` to enforce deterministic filter/guard ordering, per-route caching/compression resolution, `@Generated` exclusion, and processor hygiene.
3. Migrate all `kestrel-aot-features-*` and `kestrel-aot-media-json` extensions onto `io.kestrel.aot.support` and fix `@Idempotent`+security/rate-limit, `@Valid List<T>`, `AvajeJsonImports`, `SecurityAotExtension`, `LocksAotExtension`, `HttpClientAotExtension`, and `MigrationsAotExtension`.
4. Add compile-testing and live AOT composition tests in `kestrel-aot-core`, feature AOT modules, and `kestrel-aot-example`, then run Spotless, Checkstyle, Error Prone/NullAway, and full 71-module `./mvnw -o clean verify`.
