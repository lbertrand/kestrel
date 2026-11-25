# Feature: Distribution Packaging (`kestrel-bom` & Processor Bundle)

## Vision
Make adopting Kestrel effortless in downstream Maven and Gradle projects through a `kestrel-bom`, a single-coordinate `kestrel-aot-processors` bundle, and optional thin starters—while preserving Kestrel's strict Triple-Module isolation (`runtime` vs. `-api` vs. `annotationProcessorPaths`) with zero runtime processor or annotation bloat.

## Technical Rationale
Kestrel's Triple-Module architecture serves two essential guarantees:
1. **Clean programmatic classpaths**: `@Retention(RetentionPolicy.SOURCE)` annotations live in `*-api` modules so programmatic users cannot accidentally import inert AOT annotations.
2. **Zero processor bloat in production**: AOT processors (`kestrel-aot-*`, JavaPoet, AutoService) run strictly on `annotationProcessorPaths` and never enter runtime JARs, containers, or Project Leyden AOT caches.

As the ecosystem grows past 34+ modules, however, listing individual `<version>` tags and 8–10 `<annotationProcessorPaths>` entries in every downstream service becomes verbose and error-prone (especially aligning `avaje-jsonb-generator` with `kestrel-media-json`). Dedicated packaging artifacts solve the ergonomics problem without weakening module boundaries.

## Specification

### 1. `kestrel-bom` (`<packaging>pom</packaging>`)
A pure `<dependencyManagement>` Bill of Materials pulling zero transitive dependencies on its own:
*   Pins every `io.kestrel:*` module (`kestrel-core`, `kestrel-media-json`, all `kestrel-features-*`, all `kestrel-aot-*`, `kestrel-testing`, `kestrel-aot-testing`, starters, and `kestrel-aot-processors`) to `${project.version}`.
*   Pins aligned companion build/compile dependencies (`io.avaje:avaje-jsonb-generator`, `org.jspecify:jspecify`).
*   Supports Maven `<type>pom</type><scope>import</scope>` and Gradle `implementation(platform("io.kestrel:kestrel-bom:..."))`.

### 2. `kestrel-aot-processors` (Empty-JAR Processor Aggregator)
An empty-JAR aggregator (`<packaging>jar</packaging>`, `jacoco.skip=true`) so it works seamlessly in both Maven `<annotationProcessorPaths>` and Gradle `annotationProcessor(...)` without `<type>pom</type>` quirks:
*   Declares transitive dependencies on `kestrel-aot-core`, `kestrel-aot-media-json`, `io.avaje:avaje-jsonb-generator`, and all `kestrel-aot-features-*` processors.
*   Because `KestrelAotExtension` implementations are inert unless their annotations are present, downstream AOT projects replace 8–10 `<path>` entries with one coordinate:
```xml
<annotationProcessorPaths>
  <path>
    <groupId>io.kestrel</groupId>
    <artifactId>kestrel-aot-processors</artifactId>
    <version>${kestrel.version}</version>
  </path>
</annotationProcessorPaths>
```

### 3. Optional Thin Starters
*   **`kestrel-starter-web`**: Aggregates programmatic core + JSON + validation + observability + CORS + config.
*   **`kestrel-starter-aot-web`**: Aggregates `kestrel-starter-web` plus the matching `kestrel-aot-*-api` annotation modules (`<scope>provided</scope>`-friendly or compile-time only, zero processor leakage).
*   Both starters remain purely optional; users who want minimal footprint can still pick individual modules under `kestrel-bom`.

### 4. Downstream Consumer Ergonomics
```xml
<dependencyManagement>
  <dependencies>
    <dependency>
      <groupId>io.kestrel</groupId>
      <artifactId>kestrel-bom</artifactId>
      <version>1.0.0</version>
      <type>pom</type>
      <scope>import</scope>
    </dependency>
  </dependencies>
</dependencyManagement>
```
And in Gradle Kotlin DSL:
```kotlin
dependencies {
  implementation(platform("io.kestrel:kestrel-bom:1.0.0"))
  implementation("io.kestrel:kestrel-starter-aot-web")
  annotationProcessor("io.kestrel:kestrel-aot-processors")
}
```

## Implementation Plan
1.  Create `kestrel-bom/pom.xml`, register it in root `pom.xml`, and allowlist packaging artifacts in `ModuleSymmetryArchTest`.
2.  Create `kestrel-aot-processors/pom.xml` and validate single-coordinate `<annotationProcessorPaths>` compilation in `kestrel-aot-example` (or a dedicated consumer verification test).
3.  Create `kestrel-starter-web` and `kestrel-starter-aot-web`, verify clean runtime/compile classpaths (`maven-enforcer-plugin` / ArchUnit), and document Maven + Gradle setup.
