# Feature: Developer Ergonomics (Part 2) - Exceptions & Declarative AOT

## Vision
Once the foundation is solid, Kestrel must eliminate boilerplate in error handling and make AOT mode truly declarative. This phase simplifies the common "90% use cases" while strictly adhering to the Direct Invocation Rule.

## Technical Rationale
Modern web frameworks should minimize low-level plumbing. Global exception mapping removes `try-catch` boilerplate from handlers, and "Return Style" handlers allow developers to write pure business logic. For AOT, these mappings must be resolved at build-time to avoid the performance penalty of runtime registries.

## Specification

### 1. Global Exception Mapping
Allows mapping specific Java exceptions to HTTP status codes and bodies.
```java
Kestrel.create()
    .exception(ProductNotFoundException.class, (ex, res) -> {
        res.notFound(new ErrorResponse(ex.getMessage()));
    });
```
> **Strict AOT Rule**: The generator must wrap the controller call in a `try-catch` block that **directly invokes** the mapper, bypassing runtime lookup maps.

### 2. "Return Style" Handlers & Flexible Responses
Support for a more functional interface that returns objects directly.
```java
// Simple Return
router.get("/products/{id}", (req) -> {
    return service.findById(req.pathParam("id")); // Automatically wrapped in 200 OK
});

// Flexible Response Wrapper (Status, Headers + Body)
router.post("/products", (req) -> {
    var product = service.create(req.body(Product.class));
    return Response.status(202)
                   .header("X-Job-ID", "123")
                   .body(product); // AOT generator handles unwrapping and serialization
});
```

### 3. Declarative Server Features (AOT)
Enable feature configuration directly on the application entry point via annotations.
```java
@Kestrel(
    staticFiles = @StaticFiles(path = "/static", mapping = "/"),
    cors = @Cors(allowedOrigins = "*")
)
public class MyApp {}
```

### 4. Testing Ergonomics
Simplify AOT test setup with a meta-annotation.
```java
@KestrelAotTest // Meta-annotation for @KestrelTest(AotAppProvider.class)
class MyAppTest { ... }
```

### 5. Programmatic "Safe" Shortcuts
Reduce verbosity for programmatic users while maintaining zero-reflection safety and Facade Integrity.
```java
// Before: ADAPTER.toJson(obj, res.outputStream());
// After (via Kestrel's MediaWriter<T> / MediaCodec<T> facade, Phase 14):
res.ok(obj, MY_OBJECT_CODEC);
```
> **Strict Parity Rule**: All AOT features—global exception mappers, return-style handlers, and declarative `@Kestrel` configuration—must compile down to calls against these exact public programmatic APIs, with zero runtime magic or hidden reflection.

### 6. Unified AOT Startup
Abstract away the generated `_AotApplication` suffix.
```java
public class MyApp {
    public static void main(String[] args) {
        // Automatically finds and starts MyApp_AotApplication
        Kestrel.run(MyApp.class, args);
    }
}
```

### 7. Consistent String Support
Ensure `req.body(String.class)` works consistently in both Programmatic (via registered `StringMediaSupport`) and AOT (via `PlainMediaGenerator`) modes, without relying on underlying framework defaults.

## Implementation Plan
1.  **Exception SPI**: Create `ExceptionMapper` registry in `KestrelBuilder`.
2.  **Global Handler**: Implement a handler wrapper in the Helidon adapter that catches `Throwable` and delegates to the mapper.
3.  **Result Interface**: Introduce `ResultHandler<T>` and `Response<T>` wrapper. Update `Router` to accept these functional interfaces.
4.  **AOT Metadata**: Update the `@Kestrel` marker to support declarative feature configuration.
5.  **Direct-Call Generation**: Refactor `RouteAnnotationExtension` to generate direct exception handling and result wrapping logic.
6.  **Testing Enhancements**: Add `@KestrelAotTest` annotation to `kestrel-aot-testing`.
7.  **Core Enhancements**: 
    *   Add `send(T body, MediaWriter<T> writer)` / `ok(T body, MediaWriter<T> writer)` to `KestrelResponse` (unified via Phase 14's `MediaCodec<T>` facade).
    *   Implement `Kestrel.run(Class<?> appClass)`.
    *   Implement `StringMediaSupport` in `kestrel-core`.
