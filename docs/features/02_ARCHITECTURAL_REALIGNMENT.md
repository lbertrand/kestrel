# Feature: Architectural Realignment (Programmatic-First)

## Vision
Establish a "Programmatic First" foundation for Kestrel. The framework should be fully functional and elegant using its programmatic API, with AOT acting as a powerful, non-intrusive optimization layer on top. This realignment ensures consistency, testability, and a clear modular structure.

## Technical Rationale
The previous architecture was heavily coupled to AOT, making simple tasks like unit testing or local experimentation difficult. By moving to a programmatic core, we create a stable domain model that AOT can then "fill in" at build-time.

Architectural Pillars:
*   **No Runtime Reflection**: All routing and mapping must be resolved at compile-time.
*   **Facade Integrity**: Never leak Helidon or Avaje types to the public API.
*   **Absolute Symmetrical Modularity**: All extensions must follow the Triple-Module pattern.

## Specification

### 1. The Triple-Module Pattern
Every feature (Media, Validation, DI) must be split into three distinct modules to maintain clean dependencies:
1.  **Metadata (API)**: `kestrel-aot-<feature>-api` (Contains only annotations and markers).
2.  **AOT Implementation**: `kestrel-aot-<feature>` (Contains processors and generators).
3.  **Runtime Implementation**: `kestrel-<feature>` (Contains the programmatic engine).

### 2. Programmatic Core API
The `kestrel-core` module provides the fluent DSL:
```java
Kestrel.create()
    .port(8080)
    .routes(r -> {
        r.get("/hello", (req, res) -> res.ok("World"));
        r.group("/api", api -> {
            api.post("/data", (req, res) -> { ... });
        });
    })
    .build()
    .start();
```

### 3. Request/Response Facades
`KestrelRequest` and `KestrelResponse` wrap the underlying Helidon Nima types, ensuring we can swap the engine in the future without breaking user code.

## Implementation Plan
1.  **Core Refactor**: Extract `Router`, `Route`, and `KestrelBuilder` into `kestrel-core`.
2.  **Symmetrical Alignment**: Rename and restructure all existing modules to match the Triple-Module pattern.
3.  **Discovery Layer**: Implement `ServiceLoader` discovery in `HelidonKestrel` to automatically pick up installed `MediaSupport` and `ServerFeature` modules.
4.  **AOT Bootstrap**: Update `CoreAotExtension` to generate a `_AotApplication` class that simply uses the programmatic `KestrelBuilder` to wire up discovered routes.