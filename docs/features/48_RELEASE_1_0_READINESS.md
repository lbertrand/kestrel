# Phase 48: 1.0.0 Release Readiness & Maven Central Packaging

## 1. Vision

Moving Kestrel from `1.0.0-SNAPSHOT` to a stable `1.0.0` release requires more than passing unit tests: every publishable module must ship clean source and Javadoc JARs, reproducible build timestamps, complete Maven Central POM metadata, verified BOM/starter coordinates, and a green quality gate across ArchUnit, JaCoCo, and Pitest.

Phase 48 hardens Kestrel's release engineering, public API Javadocs, and Maven Central publishing pipeline for `1.0.0`.

---

## 2. Technical Rationale

* **Maven Central Compliance & Reproducibility**: Publishing to Maven Central requires `sources.jar`, `javadoc.jar`, GPG signatures, `<licenses>`, `<developers>`, `<scm>`, and `<url>` metadata in `pom.xml` / `kestrel-bom/pom.xml`, plus `project.build.outputTimestamp` for reproducible builds.
* **Public API & Packaging Integrity**: Auditing all public packages ensures zero missing Javadocs, 100% `@NullMarked` coverage, and verified consumption of `kestrel-bom`, `kestrel-aot-processors`, `kestrel-starter-web`, and `kestrel-starter-aot-web` by external Maven/Gradle builds without processor or internal dependency leakage.

---

## 3. Specification

### 3.1 Release Profile & POM Metadata (`pom.xml` & `kestrel-bom/pom.xml`)
* **Maven Central Metadata**: Complete `<url>`, `<licenses>`, `<developers>`, `<scm>`, and `<distributionManagement>` / Central Portal publishing configuration on both root `pom.xml` and standalone `kestrel-bom/pom.xml`.
* **`-Prelease` Profile**: Configures `maven-source-plugin` (`jar-no-fork`), `maven-javadoc-plugin` (`jar`), reproducible `project.build.outputTimestamp`, and optional GPG signing for release tags.

### 3.2 Public API Audit & Consumer Verification
* **Javadoc & API Audit**: Verify all public classes/methods/records across `kestrel-core`, `kestrel-media-*`, `kestrel-features-*`, `kestrel-aot-*-api`, `kestrel-testing`, and `kestrel-aot-testing` pass `maven-javadoc-plugin` cleanly.
* **Downstream Consumer Smoke Check**: Verify `kestrel-bom` + `kestrel-starter-web` / `kestrel-starter-aot-web` + `kestrel-aot-processors` resolution and ArchUnit (`PackagingAndBomArchTest`, `ModuleSymmetryArchTest`, `FacadeIntegrityArchTest`, `ZeroReflectionArchTest`) + Pitest mutation thresholds.

---

## 4. Implementation Plan

1. Audit and complete public API Javadocs across all publishable modules so `maven-javadoc-plugin` passes with zero errors.
2. Add Maven Central POM metadata and `-Prelease` profile (`maven-source-plugin`, `maven-javadoc-plugin`, reproducible `outputTimestamp`) to root `pom.xml` and `kestrel-bom/pom.xml`.
3. Run full `./mvnw -o clean verify -Prelease` and mutation testing gates to confirm `1.0.0` release readiness.
