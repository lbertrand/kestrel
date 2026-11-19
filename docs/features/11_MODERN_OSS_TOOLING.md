# Feature: Modern OSS Tooling & Quality Guardrails

## Vision
Integrate industry-standard quality tools to automate architectural integrity, compile-time null safety, code quality, and mutation testing. As an open-source project, Kestrel must be self-policing to ensure long-term maintainability.

## Technical Rationale
Maintaining strict architectural rules (like "Zero Runtime Reflection," "Facade Integrity," and the "Triple-Module Pattern") is difficult via manual review alone. Automated static analysis and architectural unit tests catch violations at build time, **JSpecify + NullAway** eliminate entire classes of `NullPointerException` bugs across public APIs, and mutation testing verifies that our 90%+ test coverage actually catches behavioral regressions.

## Specification

### 1. Architectural Guardrails (ArchUnit)
Automated tests across modules enforcing:
*   **Dependency Hygiene (Facade Integrity)**: No `io.helidon.*` or `io.avaje.*` types may appear in public `io.kestrel.*` API signatures.
*   **Strict Zero-Reflection Discipline**: No `java.lang.reflect` imports or calls (such as `Method.invoke`, `Field.setAccessible`, or reflective type scanning) in **any** Kestrel implementation module—both programmatic and AOT.
*   **Module Symmetry**: Every `kestrel-aot-(media|features)-<name>` module adheres to the Triple-Module pattern alongside its `-api` and runtime modules.

### 2. Compile-Time Null Safety & Static Analysis (JSpecify + Error Prone + NullAway)
*   **JSpecify 1.0 + NullAway**: Annotate public `io.kestrel.*` packages with `@NullMarked` / `@Nullable` (`org.jspecify.annotations`) and enforce via Error Prone (`-XepOpt:NullAway:JSpecifyMode=true`).
*   **Java 25 Compiler Configuration**: Configure Error Prone on Java 25 LTS with the required `jdk.compiler` `--add-exports` JVM/compiler flags.
*   **Virtual-Thread Hygiene**: Detect risky `ThreadLocal` usage (preferring Java 25 `ScopedValue`) and banned runtime reflection / lookup calls.

### 3. Mutation Testing (Pitest)
Going beyond line coverage to verify test assertion strength:
*   **Goal**: Achieve a mutation score of > 85% for core modules (`kestrel-core`, `kestrel-aot-core`, `kestrel-media-json`, `kestrel-aot-media-json`).

## Implementation Plan
1.  **ArchUnit Suite**: Implement a comprehensive suite of architectural tests enforcing zero `java.lang.reflect` across programmatic and AOT modules and zero `io.helidon.*` / `io.avaje.*` API leaks.
2.  **Error Prone & NullAway (JSpecify)**: Configure `maven-compiler-plugin` with Error Prone, NullAway (`JSpecifyMode=true`), and Java 25 `--add-exports` flags, and add `@NullMarked` contracts to public packages.
3.  **Pitest Setup**: Configure Pitest in the root POM targeting critical core and AOT modules.
4.  **Security Audit**: Integrate a dependency vulnerability scanner (e.g., OWASP Dependency-Check) into the CI pipeline.
