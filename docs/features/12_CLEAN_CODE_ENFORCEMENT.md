# Feature: Clean Code Enforcement

## Vision
To maintain Kestrel as a world-class, high-performance framework, we must ensure the codebase remains readable, modular, and free of technical debt. This plan establishes automated guardrails that prevent "code rot" by enforcing small methods, low complexity, and clean import management.

## Technical Rationale
As a framework grows, method complexity and class size tend to increase, making the code harder to audit for performance and security. By enforcing strict thresholds at the build level, we force modularity and separation of concerns from the start. Tools like OpenRewrite allow us to automate the heavy lifting of refactoring, while Checkstyle and JaCoCo act as continuous quality gates.

## Specification

### 1. Import & Type Management
*   **No Star Imports**: All imports must be explicit. `import java.util.*` is strictly forbidden.
*   **Import Ordering**: Standardized as: `java.*`, `javax.*`, `io.kestrel.*`, then others.
*   **FQN Elimination**: Use of Fully Qualified Names (e.g., `java.util.List`) inside method bodies or signatures is forbidden if the type can be imported.
*   **Static Imports**: Restricted to testing frameworks (AssertJ, Mockito) only.

### 2. Design Thresholds (Checkstyle)
*   **Max Method Length**: 60 lines (excluding comments).
*   **Max Parameter Count**: 7 parameters per method.
*   **Max Cyclomatic Complexity**: 10 per method.
*   **Max Class Length**: 500 lines.
*   **Max Anonymous Inner Class**: 20 lines.

### 3. Logic Integrity (JaCoCo)
*   **Complexity Coverage**: 80%+ at the bundle level.
*   **Line Coverage**: 90%+ at the bundle level.

## Implementation Plan

### Step 1: Automated "Deep Clean" (OpenRewrite)
1.  Integrate `rewrite-maven-plugin`.
2.  Run `ExpandStarImports` to fix all `*` imports.
3.  Run `SimplifyFullyQualifiedCommonTypeNames` to remove inline package names.
4.  Run `CommonStaticAnalysis` to modernize and simplify logic.

### Step 2: Continuous Enforcement (Checkstyle & Spotless)
1.  Create `kestrel_checkstyle.xml` (Based on **Google Java Style** with strict design guardrails).
2.  Update root `pom.xml` to fail on Checkstyle errors.
3.  Configure Spotless to expand wildcards automatically.

### Step 3: Logic Hardening (JaCoCo)
1.  Update `pom.xml` to add the `COMPLEXITY` limit to the JaCoCo check goal.

### Step 4: AOT Generator Compliance
1.  Ensure all generated `RouteProvider` code satisfies these rules by default (small helper methods, clean imports).
