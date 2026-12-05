# Phase 43: 1.0.0 Release Readiness, Showcase Refresh & Documentation

## 1. Vision

Across Phases 1–42, Kestrel has grown into a full-stack, zero-reflection Java 25 web framework with 60+ symmetrical modules. Before tagging `1.0.0`, the reference examples, top-level documentation, Javadocs, and Maven Central release/BOM ergonomics must reflect the complete modern feature set and pass a clean release dry-run.

Phase 43 refreshes `kestrel-example` and `kestrel-aot-example` into cohesive end-to-end showcase applications, updates `README.md` and `docs/design.md`, and hardens Maven Central `1.0.0` release packaging.

---

## 2. Technical Rationale

* **Living Reference Examples**: `kestrel-example` (Programmatic) and `kestrel-aot-example` (AOT) act as living integration suites and onboarding templates. Updating both to demonstrate JDBC migrations + `@Repository`, `@Valid`, `@RateLimit`, `@Idempotent`, `@CacheSpec`, `@OutboxRelay`/`@OutboxHandler`, `@Observe(jsonLogging = true, accessLog = true)`, `@OpenApi`, and Project Leyden AOT Cache scripts guarantees all features compose cleanly end-to-end.
* **Complete Public API Documentation**: Auditing public types across `kestrel-core` and feature/API modules ensures consistent Javadocs, `@NullMarked` coverage, and accurate `README.md` / `docs/design.md` quickstarts without stale API references.
* **Reproducible `1.0.0` Release Pipeline**: Configuring deterministic build timestamps (`project.build.outputTimestamp`), source/javadoc JAR generation, and `kestrel-bom` + `kestrel-starter-*` + `kestrel-aot-processors` smoke tests ensures downstream Maven and Gradle consumers get clean artifacts from day one.

---

## 3. Specification

### 3.1 Showcase Refresh (`kestrel-example` & `kestrel-aot-example`)
* **`kestrel-aot-example`**: Reference order/inventory service using `@Kestrel`, `@Migrations`, `@Repository`, `@Mapper`, `@CacheSpec`, `@RateLimit`, `@Idempotent`, `@OutboxRelay` / `@OutboxHandler`, `@Observe(jsonLogging = true, accessLog = true)`, `@OpenApi`, and `@KestrelAotTest` slice tests.
* **`kestrel-example`**: Programmatic parity example wiring `Database`, `Cache`, `RateLimiter`, `IdempotencyFilter`, `Outbox` / `OutboxRelay`, `OpenApi`, and `Observability` explicitly with zero AOT processors.

### 3.2 Documentation & Release Packaging (`README.md`, `docs/design.md`, `pom.xml`)
* **Documentation**: Update `README.md` (feature matrix, quickstart for `kestrel-starter-aot-web` + `kestrel-aot-processors` + `kestrel-bom`, Java 25 Leyden AOT Cache commands) and `docs/design.md` (updated module architecture diagram and Triple-Module catalog).
* **Release Profile (`-Prelease`)**: Enable `maven-source-plugin`, `maven-javadoc-plugin` (`-Xdoclint:none` or clean doclint), reproducible `project.build.outputTimestamp`, and clean `mvn verify -Prelease` validation across all publishable modules.

---

## 4. Implementation Plan

1. Refresh `kestrel-example` and `kestrel-aot-example` with end-to-end tests exercising the full feature stack.
2. Update `README.md` and `docs/design.md` to reflect all implemented modules, BOM coordinates, and Java 25 Leyden tuning.
3. Add `-Prelease` profile (sources + javadocs + reproducible timestamps) in root `pom.xml` and verify `kestrel-bom` and starters.
4. Run full `./mvnw -o clean verify -Prelease` and confirm all Spotless, Checkstyle, Error Prone, JaCoCo, and ArchUnit gates pass.
