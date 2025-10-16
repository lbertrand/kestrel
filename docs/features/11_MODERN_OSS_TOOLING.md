# Feature: Modern OSS Tooling & Quality Guardrails

## Vision
Integrate industry-standard quality tools to automate architectural integrity, code quality, and mutation testing. As an open-source project, Kestrel must be self-policing to ensure long-term maintainability.

## Technical Rationale
Maintaining strict architectural rules (like "Zero-Reflection" and the "Triple-Module Pattern") is difficult via manual review. By using automated guardrails, we ensure that every contributor follows the project's core principles. Mutation testing ensures our test suite is actually effective at catching bugs, not just increasing line numbers.

## Specification

### 1. Architectural Guardrails (ArchUnit)
Automated tests that enforce:
*   **Dependency Hygiene**: No Helidon types leaked to public API.
*   **AOT Discipline**: No `java.lang.reflect` calls allowed in implementation modules.
*   **Module Symmetry**: Ensure Every `kestrel-aot-*` module has a corresponding `*-api` and `kestrel-*` runtime.

### 2. Static Analysis (Error Prone)
Custom checkstyle and Error Prone rules to detect:
*   Usage of `ThreadLocal` (warn about virtual thread risks).
*   Non-AOT compliant serialization calls.

### 3. Mutation Testing (Pitest)
Going beyond line coverage to ensure that if code changes, tests fail.
*   **Goal**: Achieve a mutation score of > 85% for core modules.

## Implementation Plan
1.  **ArchUnit Suite**: Implement a comprehensive suite of architectural tests in `kestrel-core`.
2.  **Error Prone Integration**: Configure the Maven compiler plugin to use Error Prone with custom rules.
3.  **Pitest Setup**: Add Pitest to the root POM and configure it to run against the most critical implementation modules.
4.  **Security Audit**: Integrate a dependency vulnerability scanner (e.g., OWASP Dependency-Check) into the CI pipeline.
