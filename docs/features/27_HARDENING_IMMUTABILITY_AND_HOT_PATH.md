# Feature: Framework Hardening, Immutability & Hot-Path Optimization

## Vision
Make Kestrel's runtime as lean, fast, immutable, and thread-safe as possible before introducing OpenAPI generation and Structured Concurrency / Background Scheduling, while projecting those same virtual-thread and immutability best practices directly onto user applications at compile time.

## Technical Rationale
A pre-Phase-28 audit of the 44-module codebase, fat JARs, and JFR allocation profiles surfaced four high-leverage improvements:
1. **Runtime Footprint**: `kestrel-aot-core-api` pulled `com.palantir.javapoet:javapoet` at `compile` scope, leaking 37 code-generation classes into runtime AOT applications and fat JARs.
2. **Hot-Path Allocations**: `HelidonKestrelHandlerAdapter` created `HeaderName` instances and `FilterChainImpl` objects on every request; `HelidonKestrelRequest` allocated `HeaderName` objects on common header lookups; `Response` wrapped `Map.of()` in `Collections.unmodifiableMap(new LinkedHashMap<>(...))`; `TraceContext` allocated `byte[]` IDs and regex-split `traceparent`; and `JwtAuthenticator`, `PermissionMatcher`, and `CorsFilter` used `String.split(...)` regexes on request paths.
3. **Immutability & Lifecycle Safety**: `DefaultConfig` retained a `Properties` (`Hashtable`) instance, `HelidonKestrel` had non-idempotent `stop()` and unregistered shutdown hooks, `Router.Route` did not defensively copy its lists, and `JdbcSupport.query(...)` returned a mutable `ArrayList`.
4. **User-Facing Guardrails**: Framework ArchUnit rules protect Kestrel's own modules, but downstream applications also need compile-time protection against virtual-thread pinning (`synchronized`), mutable shared state on `@Path`/`@Singleton`/`@Filter` beans, and `ThreadLocal` / legacy mutable collection fields.

## Specification
* **Clean Runtime Classpath**: Mark `javapoet` as `<optional>true</optional>` in `kestrel-aot-core-api` and explicit in processor modules, verified by `PackagingAndBomArchTest` and `FacadeIntegrityArchTest`.
* **Zero-Allocation Hot Paths**:
  * Cache `HeaderName` constants in `HelidonKestrelHandlerAdapter` and `HelidonKestrelRequest`.
  * Bypass `FilterChainImpl` allocation when a route has no filters.
  * Fast-path empty headers and cache empty singleton `Response` instances.
  * Replace `byte[]` + regex `split("-")` in `TraceContext` with `ThreadLocalRandom.nextLong()` + `HexFormat.toHexDigits` and fixed-offset 55-char ASCII parsing.
  * Replace runtime `.split(...)` regexes in `JwtAuthenticator`, `PermissionMatcher`, and `CorsFilter` with `indexOf` scanning and pre-split claim paths.
* **Immutability & Thread-Safety**: Freeze `DefaultConfig` properties into `Map.copyOf(...)`, make `HelidonKestrel` `start`/`stop` idempotent with `AtomicBoolean`/`AtomicReference` and shutdown-hook cleanup, defensively copy `Router.Route` and `StaticFiles` lists/records, replace `KestrelBuilder` `Optional` fields and internal `return null;` helpers (`JwksKeySource`, `HttpClientRequest`) with `@Nullable` / `Optional<T>`, and restore `Thread.currentThread().interrupt()` in `KestrelClientRequest`.
* **User & Framework Guardrails**:
  * Add `AppHygieneAotExtension` (`-Akestrel.guardrails=strict|warn|off`, default `strict`) enforcing zero `synchronized` methods, `final` static fields, `final` instance fields on `@Path`/`@Singleton`/`@Filter`, forbidding `ThreadLocal`/`HashMap`/`ArrayList`/`HashSet`/`LinkedList`/`Hashtable`/`Vector`/`Stack`/`Properties`/`SimpleDateFormat`/`Date`/`Calendar` fields on user beans and DTOs (`@Json`, `@RowMapped`, `@Table`, `@ConfigPrefix`), forbidding `Optional` fields on beans and `@Json` DTOs, and rejecting `@Nullable Optional` parameters/returns.
  * Enable Error Prone `ERROR` checks (`StringCaseLocaleUsage`, `DefaultCharset`, `MutablePublicArray`, `ModifyCollectionInEnhancedForLoop`, `MixedMutabilityReturnType`, `JavaUtilDate`, `StringSplitter`, `ReferenceEquality`, `BoxedPrimitiveEquality`, `CollectionUndefinedEquality`, `EqualsGetClass`, `MissingOverride`, `CatchAndPrintStackTrace`, `ObjectToString`, `TimeUnitConversionChecker`, `StreamResourceLeak`, `NullableOptional`, `OptionalNotPresent`) and ArchUnit checks (`ThreadSafetyAndVirtualThreadArchTest`, `NullSafetyAndHygieneArchTest`) for `@NullMarked`, zero `@NullUnmarked` in runtime/API packages, zero `Optional` fields, legacy field types, `System.out`/`System.err`, and immutable public value types.

## Implementation Plan
1. Remove `javapoet` transitive leakage from `kestrel-aot-core-api`.
2. Apply hot-path optimizations and immutability/thread-safety fixes in `kestrel-core`, `kestrel-features-jdbc`, `kestrel-features-security`, and `kestrel-features-cors`.
3. Implement `AppHygieneAotExtension` in `kestrel-aot-core` and update `ApiRoutes` in `kestrel-aot-example`.
4. Strengthen Error Prone and ArchUnit rules, add targeted unit/regression tests, verify all 44 modules + Pitest + live benchmarks.
