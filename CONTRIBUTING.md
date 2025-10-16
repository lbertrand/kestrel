# Contributing to Kestrel

First off, thank you for considering contributing to Kestrel! We welcome any and all help. This document outlines the conventions to follow to ensure our codebase remains consistent, high-quality, and easy to navigate.

## Architectural Principles

*   **No Runtime Reflection:** The framework avoids runtime reflection in its core components. This is crucial for performance, AOT compatibility, and to ensure that the framework is transparent and easy to understand.
*   **"No Magic":** We prefer explicit configuration and conventions over "magical" behaviors that happen implicitly. Code should be easy to read and debug.
*   **Facade Abstraction:** Kestrel's public API must remain pure and not expose underlying implementation details (such as Helidon types). All Helidon-specific logic must be confined to internal packages. For a full explanation of this principle, see the "Facade Abstraction" pillar in our [Design Document](docs/design.md).
*   **Developer Experience (DX) First:** The framework should be a joy to use. This means clear APIs, helpful error messages, and a fast feedback loop.

## Getting Started

Before you begin, please ensure your development environment is set up with:

1.  **Java 25:** This is a firm requirement.
2.  **Apache Maven:** We use Maven for dependency management and to enforce our build lifecycle.

The project uses a standard Maven project structure. You can build the entire project from the root directory using:
```shell
mvn clean install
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

## Code Quality and Style

To maintain high standards, we enforce strict code quality rules via **Checkstyle** and **Spotless**, and use **OpenRewrite** for automated modernization.

### 1. Code Formatting (Spotless)
We use **Spotless** with **Google Java Format** to enforce a consistent style.
*   **Automatic Check**: `mvn clean validate` runs formatting checks automatically.
*   **Manual Fix**: Run `mvn spotless:apply` to automatically format your code.

### 2. Static Analysis & Design Constraints (Checkstyle)
We enforce strict design thresholds to prevent complexity creep.
*   **Max Method Length**: 60 lines.
*   **Max Cyclomatic Complexity**: 10.
*   **Max Class Length**: 500 lines.
*   **No Star Imports**: e.g., `import java.util.*` is forbidden.
*   **Import Order**: `java.*`, `javax.*`, `io.kestrel.*`, then others.

The build will fail if any rules are violated.

### 3. Automated Refactoring (OpenRewrite)
We use **OpenRewrite** to automate code cleanup and modernization (e.g., expanding star imports, removing unused imports).

*   **Dry Run**: Run `mvn rewrite:dryRun` to see pending changes without applying them.
*   **Apply Fixes**: To apply fixes (and re-format code afterwards), run the following command sequence. We skip checks during the rewrite phase to avoid build failures from existing violations:
    ```shell
    mvn rewrite:run -Dcheckstyle.skip -Dspotless.check.skip && mvn spotless:apply
    ```

### 4. Testing
All new features and bug fixes must be accompanied by tests.

*   **Mandatory Coverage**: We aim for **90%+ line coverage**. Every PR should maintain or increase this threshold.
*   **Checking Coverage**: Run `./mvnw clean test` to generate JaCoCo reports. Reports are generated for each module in `target/site/jacoco/index.html`.
*   **Regression Testing**: Every bug fix must include a test case that specifically reproduces the reported issue.
*   **Frameworks**: We use **JUnit 6**, **AssertJ** for fluent assertions, and **Mockito** for mocking.


Tests should be placed in the standard `src/test/java` directory.

### Performance Testing on macOS

If you are running performance tests on macOS and encounter `java.net.BindException: Can't assign requested address` errors, you may need to apply specific operating system-level tunings. These tunings address ephemeral port exhaustion and `TIME_WAIT` state issues common in high-concurrency client-side load generation.

Please refer to the dedicated guide for detailed instructions:
[macOS Performance Tuning for Kestrel Performance Tests](docs/performance-tuning-macos.md)

## Documentation

All public classes, methods, and fields must include clear and concise **Javadoc**. This is essential for maintaining the framework and for users who will rely on our APIs.

## Versioning and Release Process

### Versioning

We strictly follow **Semantic Versioning (SemVer)** (`MAJOR.MINOR.PATCH`).
- Development is done on `-SNAPSHOT` versions (e.g., `1.0.0-SNAPSHOT`).
- Stable releases have clean version numbers (e.g., `1.0.0`).

### Continuous Integration (CI)

We use GitHub Actions for CI. A workflow defined in `.github/workflows/ci.yml` runs on every pull request that targets the `main` branch. It executes the full Maven build (`./mvnw clean verify`) to ensure all tests pass and all code quality standards are met. Pull requests cannot be merged if this check fails.

### Release Workflow

Releases are created using a manual GitHub Actions workflow defined in `.github/workflows/release.yml`. This process is triggered by a maintainer and does the following:
1.  Takes a release version number as input (e.g., `1.0.0`).
2.  Updates the version in all `pom.xml` files.
3.  Commits the version change.
4.  Creates and pushes a Git tag for the new version.

---

By following these guidelines, you help us keep the Kestrel project high-quality and a pleasure to contribute to. Thank you!
