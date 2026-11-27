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
  * Add `AppHygieneAotExtension` (`-Akestrel.guardrails=strict|warn|off`, default `strict`) enforcing zero `synchronized` methods, `final` static fields, `final` instance fields on `@Path`/`@Singleton`/`@Filter`, forbidding `public` non-`final` fields, raw parameterized types (`List`, `Set`, `Map`, `Collection`, `Optional`, including nested type arguments), `ThreadLocal`/`HashMap`/`ArrayList`/`HashSet`/`LinkedList`/`Hashtable`/`Vector`/`Stack`/`Properties`/`SimpleDateFormat`/`java.util.Date`/`java.sql.{Date,Timestamp,Time}`/`Calendar` fields on user beans and DTOs (`@Json`, `@RowMapped`, `@Table`, `@ConfigPrefix`), forbidding `Optional` fields on beans and `@Json` DTOs, and rejecting `@Nullable Optional` parameters/returns.
  * Add `RouteValidation` (`kestrel-aot-core`) rejecting duplicate/conflicting routes across and within controllers (normalizing slashes and `{param}` placeholders), multiple HTTP verbs on a single handler, `@Body` on `@Get`, and multiple `@Body` parameters on one handler.
  * Extend `ValidationAotExtension` (`kestrel-aot-features-validation`, respecting `-Akestrel.guardrails=strict|warn|off`) to reject forgotten `@Valid` on `@Body` parameters whose DTO types carry validation constraints (skipping `@HttpClient` interfaces).
  * Extend `SecurityAotExtension` and `SecurityRouteGuardGenerator` (`kestrel-aot-features-security`) to reject security annotations on non-route methods, `private`/`static` route methods, class-level security annotations on non-controller classes, and duplicate trimmed values in `@RolesAllowed` / `@RequiresPermission`.
  * Enable strict `javac` `-Xlint:unchecked,rawtypes,fallthrough,try,overrides -Werror`, Error Prone `ERROR` checks (including `CheckReturnValue:ERROR` on immutable fluent API packages `io.kestrel.cors`, `io.kestrel.staticfiles`, `io.kestrel.observability`, and `io.kestrel.mapping`, plus `StringCaseLocaleUsage`, `DefaultCharset`, `MutablePublicArray`, `ModifyCollectionInEnhancedForLoop`, `MixedMutabilityReturnType`, `JavaUtilDate`, `StringSplitter`, `ReferenceEquality`, `BoxedPrimitiveEquality`, `CollectionUndefinedEquality`, `EqualsGetClass`, `MissingOverride`, `CatchAndPrintStackTrace`, `ObjectToString`, `TimeUnitConversionChecker`, `StreamResourceLeak`, `NullableOptional`, `OptionalNotPresent`), 100% `@NullMarked` + NullAway coverage across all framework production and AOT processor packages (`NullSafetyAndHygieneArchTest` enforcing zero `@NullUnmarked`), `ThreadSafetyAndVirtualThreadArchTest`, and Pitest mutation testing across runtime feature modules.

## Implementation Plan
1. Remove `javapoet` transitive leakage from `kestrel-aot-core-api`.
2. Apply hot-path optimizations and immutability/thread-safety fixes in `kestrel-core`, `kestrel-features-jdbc`, `kestrel-features-security`, and `kestrel-features-cors`.
3. Implement `AppHygieneAotExtension` and `RouteValidation` in `kestrel-aot-core`, plus colocated `@Valid` and security footgun checks in `kestrel-aot-features-validation` and `kestrel-aot-features-security`, and update `ApiRoutes` in `kestrel-aot-example`.
4. Strengthen `javac` `-Xlint`/`-Werror`, Error Prone (`CheckReturnValue`), NullAway (`@NullMarked`), ArchUnit, and Pitest mutation rules, add targeted unit/regression tests, and verify all 44 modules + Pitest + live benchmarks.
