# Feature: Developer Ergonomics (Part 2) - Global Exceptions, Return Handlers & Declarative AOT

## Vision
Once the zero-reflection `MediaCodec<T>` foundation is in place, Kestrel eliminates boilerplate in error handling, response construction, and AOT bootstrap while preserving **Rule 1 (No Runtime Reflection)**, **Rule 2 (Facade Integrity)**, **Rule 6 (Triple-Module Symmetry)**, and **Rule 7 (Direct Invocation Rule)**. Every AOT convenience compiles down cleanly to explicit programmatic calls.

## Technical Rationale
Modern web frameworks minimize repetitive plumbing—`try-catch` blocks around handlers, verbose `res.ok(...)` mutations, and manual wiring of generated providers. In Kestrel:
*   **Zero Runtime Lookup Maps**: Programmatic exception mappers pre-sort types by inheritance depth without reflection, while AOT global `@ExceptionHandler` methods compile into a single Java 25 pattern-matching `switch (throwable)` with compiler-enforced dominance ordering.
*   **Explicit Codec Safety**: Return-style programmatic handlers avoid `MediaContext` and runtime reflection via an explicit-codec 3-argument `Router` overload and a `Response<T>` wrapper, while AOT unwraps `Response<T>` at compile time against the method's `@Json` / `@Text` media generator.
*   **Decoupled Composable Features**: Feature annotations (starting with `@StaticFiles`) live in their own `-api` modules alongside `@Kestrel` rather than adding cross-module attributes to `@Kestrel`.

---

## Specification

### 1. Global Exception Mapping (Workstream 1)

#### Programmatic API (`kestrel-core`)
*   **`ExceptionHandler<E extends Throwable>`**: Functional interface `(E exception, KestrelRequest request, KestrelResponse response) -> void` (accepting `KestrelRequest` prepares for Phase 7 RFC 9457 `instance` URIs).
*   **`ExceptionMapper`**: Low-level functional interface `boolean handle(Throwable throwable, KestrelRequest request, KestrelResponse response)`.
*   **Builder registration**:
    ```java
    Kestrel.create()
        .exception(ProductNotFoundException.class, (ex, req, res) ->
            res.notFound(new ErrorResponse(ex.getMessage()), ERROR_CODEC))
        .exceptionMapper(customMapper);
    ```
*   **Runtime semantics**: `HelidonKestrelHandlerAdapter` wraps `FilterChainImpl.next()` (covering both filters and route handlers) with a `CompositeExceptionMapper`. Custom `ExceptionMapper`s execute first in registration order, followed by typed `ExceptionHandler`s sorted by descending class hierarchy depth (subclasses before superclasses, zero reflection). Unhandled `Exception`/`Error` values propagate unmodified.

#### AOT Annotation (`kestrel-aot-core-api` + `kestrel-aot-core` + `kestrel-aot-media-json`)
*   **Global `@ExceptionHandler(status = 500)`** marks `public` methods taking **exactly one** `Throwable` subclass parameter plus optional `KestrelRequest` and/or `KestrelResponse` parameters.
*   Supports `void` (manual `KestrelResponse` or status-only / `204` no-content) and non-`void` return types using `@Json`, `@Text`, primitives, and `String` (plus `Response<T>` once Workstream 2 lands).
*   **Direct Java 25 Code Generation**: `ExceptionHandlerAotExtension` emits one `io.kestrel.generated.KestrelGeneratedExceptionMapper implements ExceptionMapper` registered via `META-INF/services/io.kestrel.ExceptionMapper` using a Java 25 pattern-matching `switch`:
    ```java
    @Override
    public boolean handle(Throwable throwable, KestrelRequest req, KestrelResponse res) {
      switch (throwable) {
        case ProductNotFoundException ex -> {
          res.status(404);
          res.send(handler0.handleProductNotFound(ex), ERROR_RESPONSE_ADAPTER);
          return true;
        }
        default -> {
          return false;
        }
      }
    }
    ```
    Handlers are sorted by descending superclass depth so compile-time dominance checks pass cleanly.

*(Controller-scoped `@ExceptionHandler` overrides are deferred to Phase 15: `docs/features/15_CORS_AND_SCOPED_EXCEPTIONS.md`.)*

---

### 2. Return-Style Handlers & `Response<T>` (Workstream 2)
*   **`Response<T>` (`kestrel-core`)**: Immutable value object holding `int status`, response headers, optional `T body`, and optional `MediaWriter<T>` (e.g., `Response.ok(body, codec)`, `Response.ok("text")`, `Response.noContent()`, `Response.status(202).header("X-Job-ID", "123").body(product, PRODUCT_CODEC)`).
*   **Programmatic `Router`**:
    *   Explicit-codec return handlers (`3-arg` overloads avoiding lambda ambiguity):
        ```java
        router.get("/products/{id}", PRODUCT_CODEC, req ->
            service.findById(req.pathParam("id").orElseThrow()));
        ```
    *   `Response`-returning handlers (`1-arg` `ResponseHandler` overloads):
        ```java
        router.post("/products", req -> {
            var product = service.create(req.body(CREATE_CODEC));
            return Response.status(202)
                .header("X-Job-ID", "123")
                .body(product, PRODUCT_CODEC);
        });
        ```
*   **AOT (`RouteAnnotationExtension`)**: Unwraps `Response<T>` return types at compile time alongside `@Json` / `@Text` and emits status, headers, and `res.send(body, CODEC)`.

---

### 3. Composable Declarative Features & Direct AOT Bootstrap (Workstream 3)
*   **`KestrelApplication` SPI & Zero-Reflection `Kestrel.run()`**:
    *   Introduce `io.kestrel.KestrelApplication` (`Kestrel createApp()`).
    *   `CoreAotExtension` generates `<App>_AotApplication implements KestrelApplication` registered in `META-INF/services/io.kestrel.KestrelApplication` with `main(String[] args)` calling `createApp().start()`.
    *   `Kestrel.run()` / `Kestrel.run(String[] args)` loads `KestrelApplication` via `ServiceLoader` and calls `createApp().start()`—eliminating reflective `Class.forName(appClass.getName() + "_AotApplication")` lookups.
*   **Direct-Call `createApp()` Generation (Rule 7)**:
    *   Extend `KestrelAotExtension` so route, exception, and feature extensions contribute direct builder statements (`builder.routes(new ...())`, `builder.exceptionMapper(new ...())`, `builder.feature(...)`) into `<App>_AotApplication.createApp()`.
*   **Declarative `@StaticFiles`**:
    *   Populate `kestrel-aot-features-static-files-api` (`@Repeatable @StaticFiles(location = ..., context = ...)`) and `kestrel-aot-features-static-files` (`StaticFilesAotExtension`), keeping `kestrel-aot-core-api` completely decoupled from individual features:
        ```java
        @Kestrel
        @StaticFiles(location = "static", context = "/")
        @StaticFiles(location = "static", context = "/assets")
        public class ExampleAotApp {
          public static void main(String[] args) {
            Kestrel.run(args);
          }
        }
        ```

*(Declarative `@Cors` / `kestrel-features-cors` is deferred to Phase 15: `docs/features/15_CORS_AND_SCOPED_EXCEPTIONS.md`.)*

---

### 4. Testing Ergonomics (Workstream 4)
*   **Meta-annotation support (`kestrel-testing`)**: Fix `KestrelTestExtension` to resolve `@KestrelTest` using JUnit Platform's `AnnotationSupport.findAnnotation(...)` instead of direct `getAnnotation(...)`.
*   **`@KestrelAotTest` (`kestrel-aot-testing`)**: Add meta-annotation for `@KestrelTest(provider = AotAppProvider.class)` and update `AotAppProvider` to delegate to generated `KestrelApplication` via `ServiceLoader` when available (falling back to `RouteProvider` and `ExceptionMapper` services).

---

### 5. Already Completed in Phase 14
*   **Programmatic `MediaWriter<T>` shortcuts**: `send`, `ok`, `created`, `badRequest`, and `notFound` overloads on `KestrelResponse`.
*   **Native `String` & Primitive Bodies**: `req.body()` (`String`) and AOT primitive parsing via `PlainMediaGenerator`.

---

## Implementation Plan

1.  **Workstream 1 — Global Exception Mapping**:
    *   Add `ExceptionHandler<E>`, `ExceptionMapper`, `KestrelBuilder.exception` / `exceptionMapper`, `CompositeExceptionMapper`, and `HelidonKestrelHandlerAdapter` catch-and-map logic in `kestrel-core`.
    *   Add `@ExceptionHandler` in `kestrel-aot-core-api`, `ExceptionHandlerAotExtension` (Java 25 `switch` mapper + `META-INF/services/io.kestrel.ExceptionMapper`) in `kestrel-aot-core`, `@Json` exception return collection in `JsonAotValidationExtension`, and `AotAppProvider` wiring in `kestrel-aot-testing`.
    *   Add unit, compile-testing, and integration tests across `kestrel-core`, `kestrel-aot-core`, `kestrel-aot-media-json`, `kestrel-aot-testing`, `kestrel-example`, and `kestrel-aot-example`.
2.  **Workstream 2 — Return-Style Handlers & `Response<T>`**:
    *   Implement `Response<T>`, `ResultHandler<T>`, `ResponseHandler`, `Router` overloads, and `HelidonKestrelHandlerAdapter` dispatch in `kestrel-core`, plus `Response<T>` compile-time unwrapping in `RouteAnnotationExtension`.
3.  **Workstream 3 — Composable Declarative Features & Direct AOT Bootstrap**:
    *   Implement `KestrelApplication` and `Kestrel.run()` / `Kestrel.run(args)` in `kestrel-core`.
    *   Refactor `CoreAotExtension` / `KestrelAotExtension` for direct `createApp()` builder generation and implement `@StaticFiles` in `kestrel-aot-features-static-files-api` and `kestrel-aot-features-static-files`.
4.  **Workstream 4 — Testing Ergonomics**:
    *   Update `KestrelTestExtension` to `AnnotationSupport.findAnnotation(...)`, add `@KestrelAotTest` in `kestrel-aot-testing`, and update `AotAppProvider` and `ExampleAotAppTest`.
