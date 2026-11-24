# Feature: Modern OSS Tooling & Quality Guardrails

## Vision
Integrate industry-standard quality tools to automate architectural integrity, compile-time null safety, thread-safety / virtual-thread hygiene, mutation testing, and dependency vulnerability scanning. As an open-source project, Kestrel must be self-policing to ensure long-term maintainability.

## Technical Rationale
Maintaining strict architectural rules (like "Zero Runtime Reflection," "Facade Integrity," and the "Triple-Module Pattern") is difficult via manual review alone. Automated static analysis and architectural unit tests catch violations at build time, **JSpecify + Error Prone + NullAway** eliminate entire classes of `NullPointerException` bugs and concurrency hazards across public APIs, and mutation testing verifies that our 90%+ test coverage actually catches behavioral regressions.

## Specification

### 1. Architectural & Thread-Safety Guardrails (`kestrel-architecture-tests` / ArchUnit `1.5.1`)
Automated tests across all framework modules enforcing:
*   **Dependency Hygiene (Facade Integrity)** (`FacadeIntegrityArchTest`): No `io.helidon.*` or `io.avaje.*` types may appear in public `io.kestrel.*` API signatures (outside internal `io.kestrel.helidon.*` and `HelidonServerFeature.helidonFeature()`), and core/AOT-API packages remain library-agnostic.
*   **Strict Zero-Reflection Discipline** (`ZeroReflectionArchTest`): No `java.lang.reflect` imports or calls (`Class.forName`, `getDeclaredMethods`, `setAccessible`, etc.) in production modules (allowing only `Type`/`Type[]` descriptors in `kestrel-media-json`), and no `ServiceLoader` in feature/media runtimes.
*   **Module Symmetry** (`ModuleSymmetryArchTest`): Parses `pom.xml` to verify every `kestrel-aot-(media|features)-<name>` module adheres to the Triple-Module pattern alongside its `-api` and runtime modules.
*   **Thread-Safety & Virtual-Thread Hygiene** (`ThreadSafetyAndVirtualThreadArchTest`):
    *   Bans `java.lang.ThreadLocal` / `InheritableThreadLocal` in production code (enforcing Java 25 `ScopedValue`).
    *   Bans non-`final` `static` fields in framework modules and bans mutable static collection/date-formatter globals (`HashMap`, `ArrayList`, `HashSet`, `LinkedHashMap`, `LinkedList`, `SimpleDateFormat`, `DateFormat`).
    *   Bans `synchronized` methods in runtime packages (preventing virtual-thread carrier pinning).
    *   Bans legacy unbounded/fixed platform thread pools (`Executors.newFixedThreadPool`, `newCachedThreadPool`, `newWorkStealingPool`, `newScheduledThreadPool`).

### 2. Compile-Time Null Safety & Concurrency Analysis (JSpecify `1.0.1` + Error Prone `2.53.0` + NullAway `0.14.4`)
*   **JSpecify + NullAway**: 26 public `io.kestrel.*` packages are annotated `@NullMarked` (with explicit `@Nullable` contracts), enforced at `ERROR` severity via `-XepOpt:NullAway:JSpecifyMode=true` and `-XepOpt:NullAway:OnlyNullMarked=true`.
*   **Java 25 Compiler Configuration**: `.mvn/jvm.config` configures the required `jdk.compiler` `--add-exports` / `--add-opens` flags for Error Prone on Java 25 LTS.
*   **Compile-Time Concurrency Checks**: Error Prone promotes `DoubleCheckedLocking`, `SynchronizeOnNonFinalField`, `LockOnBoxedPrimitive`, `StaticGuardedByInstance`, `WaitNotInLoop`, `NonAtomicVolatileUpdate`, `LockNotBeforeTry`, `FutureReturnValueIgnored`, `ThreadPriorityCheck`, and `ThreadJoinLoop` to `ERROR` (complementing Phase 10's runtime JFR guard).

### 3. Mutation Testing (Pitest `1.30.2` + `pitest-junit5-plugin:1.2.3`)
Going beyond line coverage to verify test assertion strength:
*   **Goal**: Achieve a mutation score `>= 85%` across core modules (`kestrel-core`, `kestrel-aot-core`, `kestrel-media-json`, `kestrel-aot-media-json`) via the `-Pmutation-testing` Maven profile.

### 4. Security Audit (OWASP Dependency-Check `13.0.0`)
*   Configured via the `-Psecurity-audit` Maven profile (`dependency-check-maven` `aggregate` goal, `failBuildOnCVSS=7`, `owasp-suppressions.xml`, optional `NVD_API_KEY`).

## Implementation Plan
1.  **Error Prone, NullAway & JSpecify [DONE]**: Configured `.mvn/jvm.config`, root `pom.xml`, 11 child `annotationProcessorPaths` (`combine.children="append"`), 26 `@NullMarked` `package-info.java` files, and compile-time concurrency error checks.
2.  **ArchUnit Suite [DONE]**: Created `kestrel-architecture-tests` with 4 test suites (13 rules total) enforcing Facade Integrity, Zero Reflection, Triple-Module Symmetry, and Thread-Safety / Virtual-Thread Hygiene.
3.  **Pitest Setup [DONE]**: Configured `-Pmutation-testing` with `<mutationThreshold>85</mutationThreshold>` enabled on the 4 core modules.
4.  **Security Audit & Quality Gate Script [DONE]**: Configured `-Psecurity-audit`, `owasp-suppressions.xml`, and `scripts/verify-quality-gates.sh`.

## Usage & Observed Results

```bash
# Default full 31-module quality gate (Spotless, Checkstyle, Enforcer, Error Prone + NullAway, JaCoCo, ArchUnit)
./scripts/verify-quality-gates.sh

# Pitest mutation testing on the 4 core modules (>= 85% threshold)
./scripts/verify-quality-gates.sh --mutation

# OWASP Dependency-Check security audit (fails on CVSS >= 7)
./scripts/verify-quality-gates.sh --security
```

*   **ArchUnit (`kestrel-architecture-tests`)**: `13/13` rules passing (`FacadeIntegrityArchTest`: 3, `ZeroReflectionArchTest`: 4, `ThreadSafetyAndVirtualThreadArchTest`: 5, `ModuleSymmetryArchTest`: 1).
*   **Pitest (`-Pmutation-testing`)**:
    *   `kestrel-core`: **90%** (`401/447` killed, `99%` line coverage, `91%` test strength)
    *   `kestrel-media-json`: **100%** (`2/2` killed, `100%` line coverage, `100%` test strength)
    *   `kestrel-aot-media-json`: **88%** (`81/92` killed, `99%` line coverage, `89%` test strength)
    *   `kestrel-aot-core`: **85%** (`608/716` killed, `97%` line coverage, `86%` test strength)
