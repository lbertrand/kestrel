# Feature: Complete HTTP Primitives, AOT Filters & Logging

## Vision
Close the foundational HTTP server ergonomics gap for real-world production services by exposing full incoming request metadata (headers, cookies, HTTP method, path, and URI) on `KestrelRequest`, supporting path-scoped filters in both Programmatic and AOT modes, adding `@HeaderParam` / `@CookieParam` / `@Filter` AOT codegen, and replacing `System.out`/`System.err` server lifecycle output with JDK `System.Logger`.

## Technical Rationale
Real microservices routinely inspect `Authorization`, `Idempotency-Key`, `If-None-Match`, session cookies, and request method/path in both route handlers and cross-cutting middleware. Exposing these primitives directly on `KestrelRequest` preserves Helidon Facade Integrity (`io.helidon.*` never leaks into user code), while `KestrelFilter.forPathPrefix(...)`, `@Filter(path, order)`, `@HeaderParam`, and `@CookieParam` compile down to direct, zero-reflection programmatic calls in `*_RouteProvider` and `*_AotApplication`. Adopting `java.lang.System.Logger` aligns server lifecycle output with the JDK 25 platform logging SPI without adding new external dependencies to `kestrel-core`.

## Specification

### 1. Request Metadata (`kestrel-core`)
Extend `io.kestrel.KestrelRequest` with:
*   `Optional<String> header(String name)` & `<T> Optional<T> header(String name, Class<T> type)`
*   `List<String> headers(String name)` & `Map<String, List<String>> headers()`
*   `Optional<String> cookie(String name)` & `<T> Optional<T> cookie(String name, Class<T> type)`
*   `Map<String, List<String>> cookies()`
*   `String method()`, `String path()`, `String uri()`

Type conversion in `HelidonKestrelRequest` uses a zero-reflection `RequestValueConverter` supporting `String`, `Integer`/`int`, `Long`/`long`, `Double`/`double`, `Float`/`float`, `Short`/`short`, `Boolean`/`boolean`, and `java.util.UUID`.

### 2. Path-Scoped Filters (`kestrel-core`)
*   `KestrelFilter.forPathPrefix(String pathPrefix, KestrelFilter delegate)` normalizes prefixes (leading `/`, stripping trailing `/*` or `/`) and matches exact paths or sub-paths (`reqPath.equals(prefix) || reqPath.startsWith(prefix + "/")`), avoiding sibling prefix collisions (`/api` never matches `/apiv2`).
*   `KestrelBuilder.filter(String pathPrefix, KestrelFilter filter)` registers a path-scoped global filter.

### 3. AOT Metadata & Codegen (`kestrel-aot-core-api` & `kestrel-aot-core`)
*   `@HeaderParam(String value)` (`@Target(PARAMETER)`): generates `req.header(...)` lookups and applies Phase 17 parameter validation constraints.
*   `@CookieParam(String value)` (`@Target(PARAMETER)`): generates `req.cookie(...)` lookups and applies Phase 17 parameter validation constraints.
*   `@Filter(String path default "", int order default 0)` (`@Target(TYPE)`): validates that the annotated class is a concrete `KestrelFilter`, wires its constructor dependencies (including `Config`, `@ConfigPrefix`, `ConfigRef`, services, and `@MockBean` overrides) via `BeanGraphPlanner`, and emits ordered `builder.filter(...)` or `builder.filter(path, ...)` calls in `*_AotApplication`.

### 4. Structured Server Logging (`kestrel-core`)
*   Replace `System.out.println` and `System.err.println` in `HelidonKestrel` with `System.getLogger(HelidonKestrel.class.getName())`.

## Implementation Plan
1.  Add request metadata methods to `KestrelRequest` and implement them in `HelidonKestrelRequest` with zero-reflection `RequestValueConverter`.
2.  Add `KestrelFilter.forPathPrefix` and `KestrelBuilder.filter(String, KestrelFilter)`, and switch `HelidonKestrel` to `System.Logger`.
3.  Add `@HeaderParam`, `@CookieParam`, and `@Filter` to `kestrel-aot-core-api`.
4.  Extract `RouteParameterCodegen` and add `FilterAotExtension` in `kestrel-aot-core`.
5.  Add unit, compile-testing, and `kestrel-aot-example` integration tests and verify all quality gates (`spotless`, `checkstyle`, `Error Prone + NullAway`, `ArchUnit`, `JaCoCo`, `Pitest`).
