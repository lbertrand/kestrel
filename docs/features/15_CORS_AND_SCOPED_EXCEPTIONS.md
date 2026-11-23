# Feature: CORS Feature Triple-Module & Scoped Exception Handlers

## Vision
Extend Kestrel's declarative ecosystem and error-handling expressiveness without compromising **Rule 1 (No Runtime Reflection)**, **Rule 2 (Facade Integrity)**, or **Rule 6 (Triple-Module Symmetry)**:
1.  Introduce full **CORS** support following the strict triple-module pattern (`kestrel-features-cors`, `kestrel-aot-features-cors-api`, `kestrel-aot-features-cors`).
2.  Optionally support **controller-scoped `@ExceptionHandler` methods** for route classes that need error responses tailored differently from Phase 6's global exception mapper.

## Technical Rationale
*   **CORS belongs in its own triple-module**: Unlike routing or global exception handling, CORS is an HTTP feature with specific runtime behavior and preflight/header semantics. Embedding `@Cors` into core annotations (`@Kestrel`) would violate module decoupling and Rule 6. Placing `@Cors` in `kestrel-aot-features-cors-api` allows it to compose cleanly alongside `@Kestrel` and `@StaticFiles` in AOT mode while offering an identical programmatic `Cors` feature in `kestrel-features-cors`.
*   **Global vs. Scoped Exception Handling**: Most APIs need consistent global exception-to-response formatting (delivered in Phase 6). When an individual controller needs to override a global mapping for a specific route group, controller-scoped `@ExceptionHandler` methods can be woven directly into the generated `*_RouteProvider` using a local Java 25 pattern-matching `switch`, incurring zero runtime map lookups and falling back cleanly to the global `ExceptionMapper` when unmapped.

---

## Specification

### Part A: CORS Triple-Module (`kestrel-*-features-cors`)

1.  **Runtime (`kestrel-features-cors`)**:
    *   Provide a library-agnostic, immutable programmatic `Cors` configuration implementing `HelidonServerFeature` (without leaking Helidon CORS types to users):
        ```java
        Kestrel.create()
            .feature(Cors.allowOrigins("https://app.example.com")
                .allowMethods(HttpMethod.GET, HttpMethod.POST)
                .allowHeaders("Content-Type", "Authorization")
                .exposeHeaders("X-Job-ID")
                .allowCredentials(true)
                .maxAge(Duration.ofHours(1)))
        ```
    *   Convenience preset `Cors.permissive()` (`*`) and `allowMethods(String...)`.
2.  **Metadata (`kestrel-aot-features-cors-api`)**:
    *   Standalone `@Cors` annotation placed on the `@Kestrel` application class with `allowedOrigins`, `allowedMethods`, `allowedHeaders`, `exposedHeaders`, `allowCredentials`, and `maxAgeSeconds` (`-1` default):
        ```java
        @Kestrel
        @Cors(allowedOrigins = "*")
        public class MyApp {}
        ```
3.  **AOT Extension (`kestrel-aot-features-cors`)**:
    *   `CorsAotExtension implements KestrelAotExtension` validates `@Cors` attributes at compile time and emits direct programmatic `builder.feature(Cors...)` construction inside `<App>_AotApplication.createApp()`.

### Part B: Controller-Scoped `@ExceptionHandler` (AOT & Programmatic)

1.  **AOT Scoping Rule**:
    *   Any `@ExceptionHandler` method declared inside a controller class (a class annotated with `@Path` or enclosing `@Get`/`@Post`/`@Put`/`@Delete`/`@Patch` route methods) applies **only to routes in that controller** instead of the global `KestrelGeneratedExceptionMapper`.
    *   Dedicated non-controller classes holding `@ExceptionHandler` methods remain global and feed `KestrelGeneratedExceptionMapper`.
2.  **Direct Invocation Code Generation**:
    *   For controllers declaring scoped `@ExceptionHandler` methods, `RouteAnnotationExtension` wraps controller invocations with a controller-local `handleControllerException(...)` pattern-matching `switch` helper; if none of the local cases match, `rethrowUnhandled(...)` propagates to `HelidonKestrelHandlerAdapter` where the global `ExceptionMapper` handles it.
3.  **Programmatic Scoping**:
    *   Expose `router.exception(Class<E>, ExceptionHandler<E>)` and `router.exceptionMapper(ExceptionMapper)` scoped to a `Router` group (innermost scope evaluated first, falling through to parent groups and then global `ExceptionMapper`), giving programmatic users 1:1 parity with AOT controller scoping.

---

## Implementation Plan

1.  **CORS Runtime (`kestrel-features-cors`)**:
    *   Create `kestrel-features-cors` module with `Cors` configuration builder, preflight (`OPTIONS`) and CORS response-header handling, and full unit/integration tests.
2.  **CORS AOT (`kestrel-aot-features-cors-api` & `kestrel-aot-features-cors`)**:
    *   Create `@Cors` metadata module and `CorsAotExtension` generating direct `Cors` builder calls into `<App>_AotApplication`, plus compile-testing tests and example coverage.
3.  **Scoped Exception Handlers (if required beyond Phase 6)**:
    *   Partition `@ExceptionHandler` methods between controller classes (scoped) and non-controller classes (global) in `ExceptionHandlerAotExtension` and `RouteAnnotationExtension`.
    *   Add optional group-scoped `Router.exception(...)` support in `kestrel-core` and precedence tests (scoped overrides global; unhandled falls through to global).
