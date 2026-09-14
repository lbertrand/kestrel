# Kestrel Project Context (GEMINI.md)

This file serves as the source of truth for Gemini CLI sessions to maintain architectural integrity and project continuity.

## Strict Architectural Rules
1.  **No Runtime Reflection**: All routing, parameter binding, and JSON mapping must be resolved at compile-time.
    * **Routing**: Via `kestrel-aot-core` extensions.
    * **Media**: Via delegated generation to **Avaje JsonB** (hidden behind Kestrel API).
2.  **Facade Integrity**: Never leak Helidon types (like `ServerRequest`) or implementation libraries (like Avaje) to the public API. Handlers must use `io.kestrel.KestrelRequest` and `io.kestrel.KestrelResponse`. DTOs must use `@io.kestrel.json.Json`.
3. **Modern Java Standards**: Strictly target **Java 25**. Use modern features: `records`, `var`, `switch` expressions, and the `Optional` API.
4.  **Request Handling Model**: Functional handlers must follow the signature `(req, res) -> ...` where `req` is `KestrelRequest` and `res` is `KestrelResponse`.
5.  **Module Responsibility (Colocated AOT)**:
    * Feature-specific AOT logic must reside within the functional AOT module (e.g., validation logic for JSON lives in `kestrel-aot-media-json`).
    * Standard routing annotations (`@Path`, `@Get`, etc.) live in `kestrel-aot-core-api`.
6. **Absolute Symmetrical Modularity**: All extensions must follow a strict "Triple-Module" pattern:
    * **Metadata (API)**: `kestrel-aot-(media|features)-<name>-api` (Annotations/Markers).
    * **AOT Implementation**: `kestrel-aot-(media|features)-<name>` (Processor logic).
    * **Runtime Implementation**: `kestrel-(media|features)-<name>` (Programmatic engine).
    * **Core Stack**: `kestrel-aot-core-api`, `kestrel-aot-core`, `kestrel-core`.
7. **Direct Invocation Rule (AOT)**: Generated code must never use discovery lookups (e.g., `MediaContext.writer()`, `ServiceLoader`, or Map-based registries) if the target (Adapter, Mapper, or Dependency) is known at build-time. It must always generate a direct call to the specific implementation to eliminate reflection and lookup overhead.
8. **Feature Document Structure**: Every new feature or architectural change must be documented in `docs/features/` following a strict numeric prefix (`XX_NAME.md`) and must contain the following sections: **Vision**, **Technical Rationale**, **Specification**, and **Implementation Plan**.

## Testing & Coverage Rules
1. **Mandatory Testing**: Every code change (feature or fix) MUST include corresponding tests.
2. **High Coverage Goal**: Aim for **90%+ line coverage**. While 100% is ideal, prioritize meaningful assertions over covering trivial or unreachable code.
3. **Regression Prevention**: Bug fixes MUST include a regression test that reproduces the bug before the fix.

## Current Implementation State

* **Tier 0 (Core)**: `kestrel-core` is the programmatic engine with integrated typesafe configuration.
* **AOT Engine**: `kestrel-aot-core` orchestrates build-time generation.
* **Media Ecosystem**:
    *   `kestrel-aot-media-json-api`: Generic JSON annotations.
    *   `kestrel-aot-media-json`: AOT bridge for reflection-free JSON.
    *   `kestrel-media-json`: Standard reflection-based JSON-B implementation.
* **Feature Ecosystem**:
    *   `kestrel-features-static-files`: High-performance asset serving.
    *   `kestrel-aot-features-static-files`: AOT registration logic for static files.
* **Testing**: `kestrel-testing` and `kestrel-aot-testing` provide high-level integration testing utilities.

## Current Tasks & Roadmap

### Tier 1: Core Enhancements (Active)
1.  **Clean Code Enforcement (Active)**: Implementing automated checkstyle, PMD, and spotbugs enforcement as defined in `docs/features/12_CLEAN_CODE_ENFORCEMENT.md`.
2.  **Developer Ergonomics**: Implementing filters, global exception mapping, and fluent testing API using the absolute symmetrical module hierarchy.
3.  **Universal Discovery**: `HelidonKestrel` automatically discovers Kestrel `MediaSupport` and `ServerFeature` implementations via `ServiceLoader`.

### Tier 2: IoC & Lifecycle (Planned)
1.  **AOT DI Integration**: Transition generated code to a JSR-330 compliant compile-time DI lookup via `kestrel-aot-di`.

### Tier 3: Cloud-Native (Future)
1.  **Native Image Automation**: With Avaje, `reflect-config.json` is largely unnecessary for DTOs. Focus shifts to third-party library metadata.

## CLI Usage Instructions

*   **New Sessions**: This file is read automatically. Gemini will use this as the "Save Game" state.

*   **Session Continuity**: Use `gemini --list-sessions` and `gemini --resume <ID>` to pick up specific coding threads.

*   **Updating Context**: Use `/memory add "message"` to save significant architectural changes to this document.

*   **Phase Management**: Do not mark a phase as [DONE] without explicit user confirmation. Do not start a new phase without explicit user confirmation.



## Implementation Roadmap

- **Phase 1: Zero-Reflection Media (v2)** [DONE] 👉 See [`01_AOT_MEDIA_TRANSITION.md`](./docs/features/01_AOT_MEDIA_TRANSITION.md)  
  *Goal: Integrate Avaje JsonB for reflection-free JSON on JVM and Native.*

- **Phase 2: Architectural Realignment** [DONE] 👉 See [`02_ARCHITECTURAL_REALIGNMENT.md`](./docs/features/02_ARCHITECTURAL_REALIGNMENT.md)
  *Goal: Establish "Programmatic First" core and absolute symmetrical library-agnostic module hierarchy.*

- **Phase 3: Developer Ergonomics (Part 1)** [DONE] 👉 See [`03_DEVELOPER_ERGONOMICS.md`](./docs/features/03_DEVELOPER_ERGONOMICS.md)  
  *Goal: Add filters/middleware and high-level fluent testing enhancements.*

- **Phase 4: True Zero-Reflection AOT** [DONE] 👉 See [`04_TRUE_ZERO_REFLECTION_AOT.md`](./docs/features/04_TRUE_ZERO_REFLECTION_AOT.md)  
  *Goal: Completely eliminate metadata reflection and framework lookups by switching to direct generated adapter calls.*

- **Phase 5: Typesafe Configuration** 👉 See [`05_TYPESAFE_CONFIGURATION.md`](./docs/features/05_TYPESAFE_CONFIGURATION.md)  
  *Goal: Bind properties to Java records and bridge Kestrel Config to the Helidon Config engine.*

- **Phase 6: Developer Ergonomics (Part 2)** 👉 See [`06_DEVELOPER_ERGONOMICS_P2.md`](./docs/features/06_DEVELOPER_ERGONOMICS_P2.md)  
  *Goal: Add global exception mapping (direct-call style), return-style handlers, and declarative AOT features.*

- **Phase 7: Resilience & Observability** 👉 See [`07_RESILIENCE_AND_OBSERVABILITY.md`](./docs/features/07_RESILIENCE_AND_OBSERVABILITY.md)  
  *Goal: Implement RFC 9457 Problem Details (direct-serialization style) and AOT-precompiled validation stubs.*

- **Phase 8: AOT DI & Lifecycle Automation** 👉 See [`08_AOT_DI_AND_LIFECYCLE.md`](./docs/features/08_AOT_DI_AND_LIFECYCLE.md)  
  *Goal: Transition to reflection-free, compile-time DI via a generated DIContext.*

- **Phase 9: Ecosystem Expansion** 👉 See [`09_KESTREL_ECOSYSTEM_AND_NATIVE.md`](./docs/features/09_KESTREL_ECOSYSTEM_AND_NATIVE.md)  
  *Goal: Virtual-thread-native JDBC row mappers and GraalVM Native Image hardening.*

- **Phase 10: Performance Audit & Virtual Thread Insights** 👉 See [`10_PERFORMANCE_AUDIT_AND_VIRTUAL_THREADS.md`](./docs/features/10_PERFORMANCE_AUDIT_AND_VIRTUAL_THREADS.md)  
  *Goal: Deep JFR monitoring for pinning, carrier thread pool health, and CLI-based performance scoring.*

- **Phase 11: Modern OSS Tooling & Quality Guardrails** 👉 See [`11_MODERN_OSS_TOOLING.md`](./docs/features/11_MODERN_OSS_TOOLING.md)
  *Goal: Integrate ArchUnit, Error Prone, and Mutation Testing to automate architectural and quality standards.*

- **Phase 12: Clean Code Enforcement** [DONE] 👉 See [`12_CLEAN_CODE_ENFORCEMENT.md`](./docs/features/12_CLEAN_CODE_ENFORCEMENT.md)
  *Goal: Enforce strict coding standards via Checkstyle, PMD, and SpotBugs to ensure long-term maintainability.*

- **Phase 13: Helidon JSON Evaluation & Integration** 👉 See [`13_HELIDON_JSON_INTEGRATION.md`](./docs/features/13_HELIDON_JSON_INTEGRATION.md)  
  *Goal: Evaluate native Helidon JSON (Helidon 4.4+) compile-time binding as a potential replacement or complementary engine to Avaje JsonB and Yasson.*
