# Contributing to Kestrel

First off, thank you for your interest in Kestrel! **Note:** External Issues and Pull Requests are currently closed while `1.0.0` settles; this document serves as the architectural and quality reference for the codebase.

## Architectural Principles

*   **No Runtime Reflection:** The framework avoids runtime reflection in all programmatic and AOT production modules. This is crucial for performance, Project Leyden AOT compatibility, and code transparency.
*   **"No Magic":** We prefer explicit configuration and compile-time code generation over runtime `ServiceLoader` discovery or implicit reflection.
*   **Facade Abstraction:** Kestrel's public API must remain pure and never expose underlying implementation types (such as Helidon, Avaje, or HikariCP). All implementation-specific logic must stay in internal packages. See [Design Document](docs/design.md).
*   **Triple-Module Symmetry:** Every extension follows the `kestrel-aot-(media|features)-<name>-api`, `kestrel-aot-(media|features)-<name>`, and `kestrel-(media|features)-<name>` triple-module layout.
*   **Thread-Safety & Virtual-Thread Hygiene:** Prefer Java 25 `ScopedValue` over `ThreadLocal`, avoid `synchronized` methods in runtime code to prevent virtual-thread pinning, and keep static state immutable.
*   **Developer Experience (DX) First:** Clear APIs, helpful compile-time diagnostics, and a fast feedback loop.

## Getting Started

Before you begin, please ensure your development environment is set up with:

1.  **Java 25 LTS:** This is a firm requirement.
2.  **Maven Wrapper (`./mvnw`):** Use `./mvnw` so `.mvn/jvm.config` automatically supplies the `jdk.compiler` exports required by Error Prone on Java 25.

Build and verify the entire 71-module workspace from the root directory:
```shell
./mvnw clean verify
```

## Development Workflow

### Branching Strategy

We follow the **GitHub Flow** branching model.

1.  Create a new branch from the `main` branch for any new feature or bug fix. Please use a descriptive name (e.g., `feat/add-http-client` or `fix/npe-in-router`).
2.  Do your work on the feature branch.
3.  When you are ready, open a Pull Request (PR) against the `main` branch.
4.  All PRs must pass the full build and review process before being merged.

The `main` branch is considered our single source of truth and should always be in a stable, releasable state.

### Commit Message Format

We use the **Conventional Commits** specification for our commit messages. This helps us maintain a clear and automated changelog. Each commit message should be prefixed with a type from the following list:

*   `feat`: A new feature
*   `fix`: A bug fix
*   `docs`: Documentation only changes
*   `style`: Changes that do not affect the meaning of the code (white-space, formatting, etc.)
*   `refactor`: A code change that neither fixes a bug nor adds a feature
*   `test`: Adding missing tests or correcting existing tests
*   `chore`: Changes to the build process or auxiliary tools

**Example:**
```
feat(http): add support for custom headers in responses
```

## Code Quality and Guardrails

To maintain high standards, Kestrel enforces automated formatting, static analysis, null/thread safety, architectural guardrails, coverage, and mutation testing.

### 1. Code Formatting (Spotless)
We use **Spotless** with **Google Java Format** and POM sorting to enforce a consistent style.
*   **Automatic Check**: `./mvnw clean validate` runs formatting checks automatically.
*   **Manual Fix**: Run `./mvnw spotless:apply` to automatically format Java sources and `pom.xml` files.

### 2. Static Analysis & Design Constraints (Checkstyle)
We enforce strict design thresholds via `kestrel_checkstyle.xml`:
*   **Max Method Length**: 60 lines.
*   **Max Cyclomatic Complexity**: 10.
*   **Max Class Length**: 500 lines.
*   **No Star Imports**: e.g., `import java.util.*` is forbidden.
*   **Import Order**: `java.*`, `javax.*`, `io.kestrel.*`, then others.

### 3. Compile-Time Null Safety & Concurrency (JSpecify + Error Prone + NullAway)
*   Public `io.kestrel.*` packages are annotated with JSpecify `@NullMarked` and checked at compile time with NullAway (`JSpecifyMode=true`, `OnlyNullMarked=true`).
*   Error Prone promotes concurrency bug patterns (`DoubleCheckedLocking`, `SynchronizeOnNonFinalField`, `LockOnBoxedPrimitive`, `StaticGuardedByInstance`, `WaitNotInLoop`, `NonAtomicVolatileUpdate`, `LockNotBeforeTry`, `FutureReturnValueIgnored`, `ThreadPriorityCheck`, `ThreadJoinLoop`) to `ERROR`.

### 4. Architectural & Thread-Safety Guardrails (ArchUnit)
`kestrel-architecture-tests` runs **24** ArchUnit rules during `./mvnw clean verify` enforcing:
*   **Facade Integrity** (`FacadeIntegrityArchTest`)
*   **Zero Runtime Reflection & Direct Invocation** (`ZeroReflectionArchTest`)
*   **Thread-Safety & Virtual-Thread Hygiene** (`ThreadSafetyAndVirtualThreadArchTest`)
*   **Triple-Module Symmetry** (`ModuleSymmetryArchTest`)
*   **Packaging & BOM Integrity** (`PackagingAndBomArchTest`)
*   **Null Safety & Hygiene** (`NullSafetyAndHygieneArchTest`)

### 5. Automated Refactoring (OpenRewrite)
We use **OpenRewrite** to automate code cleanup and modernization.
*   **Dry Run**: `./mvnw rewrite:dryRun`
*   **Apply Fixes**:
    ```shell
    ./mvnw rewrite:run -Dcheckstyle.skip -Dspotless.check.skip && ./mvnw spotless:apply
    ```

### 6. Testing, Coverage & Mutation Thresholds
All new features and bug fixes must be accompanied by tests using **JUnit 6**, **AssertJ**, and **Mockito**.
*   **JaCoCo Gates**: `./mvnw clean verify` enforces **90%+ line coverage** and **80%+ complexity coverage** per module.
*   **Mutation Testing (Pitest)**: Core modules (`kestrel-core`, `kestrel-aot-core`, `kestrel-media-json`, `kestrel-aot-media-json`) enforce **85%+ mutation coverage**:
    ```shell
    ./scripts/verify-quality-gates.sh --mutation
    ```
*   **Security Audit (OWASP Dependency-Check)**:
    ```shell
    ./scripts/verify-quality-gates.sh --security
    ```
*   **Regression Testing**: Every bug fix must include a test case reproducing the reported issue.

### Performance Testing on macOS

If you are running performance tests on macOS and encounter `java.net.BindException: Can't assign requested address` errors, you may need to apply specific operating system-level tunings. These tunings address ephemeral port exhaustion and `TIME_WAIT` state issues common in high-concurrency client-side load generation.

Please refer to the dedicated guide for detailed instructions:
[macOS Performance Tuning for Kestrel Performance Tests](docs/performance-tuning-macos.md)

## Documentation

All public classes, methods, and fields must include clear and concise **Javadoc**, and new features or architectural changes must be documented under `docs/features/XX_NAME.md`.

## Versioning and Release Process

### Versioning

We strictly follow **Semantic Versioning (SemVer)** (`MAJOR.MINOR.PATCH`).
- Development is done on `-SNAPSHOT` versions (e.g., `1.0.0-SNAPSHOT`).
- Stable releases have clean version numbers (e.g., `1.0.0`).

### Continuous Integration (CI)

GitHub Actions CI is defined in [`.github/workflows/ci.yml`](.github/workflows/ci.yml):
1. **`verify`** (on `push` / `pull_request` to `main`, or manual dispatch): Runs `./mvnw clean verify` on JDK 25 (Spotless, Checkstyle, Enforcer, Error Prone + NullAway, Surefire, JaCoCo, and ArchUnit).
2. **`mutation-testing`** (on `push` to `main` or manual dispatch): Runs Pitest (`-Pmutation-testing`) across core modules.
3. **`security-audit`** (weekly schedule or manual dispatch): Runs OWASP Dependency-Check (`-Psecurity-audit`, failing on CVSS >= 7).

---

By following these guidelines, you help us keep the Kestrel project high-quality and a pleasure to contribute to. Thank you!
