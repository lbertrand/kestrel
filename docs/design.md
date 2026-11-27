# Kestrel Framework: Product & Architecture Design Document

* **Status:** Active Development (Core, AOT, Ecosystem & Quality Guardrails Complete)
* **Platform Baseline:** Java 25 LTS, Helidon `4.5.7` LTS (Níma SE), Avaje JsonB `3.16`
* **Testing & Quality Baseline:** JUnit 6, JSpecify `1.0.1` + NullAway, Error Prone, Checkstyle, Spotless, ArchUnit, Pitest

---

## Abstract

**Kestrel** is an opinionated Java framework for building high-performance, cloud-native backend applications. It provides the scalability of virtual threads and non-blocking I/O with the developer experience of simple, synchronous, blocking code by fully embracing **Java 25 LTS** (Virtual Threads with JEP 491, `ScopedValue`, Project Leyden AOT Cache, and Compact Object Headers) and compile-time **Ahead-of-Time (AOT)** code generation.

The core philosophy is **"Write Blocking, Run Async."**

---

## 1. Vision & Philosophy (The "Why")

Kestrel is built on the conviction that on Java 25 LTS, reactive operator chains (`Flux` / `Mono`) are unnecessary for high-concurrency backend services.

* **Simplicity of Use, Power of Capability**: Synchronous control flow keeps stack traces clear and debuggable. Exceptions propagate directly to typed global or controller-scoped `ExceptionMapper`s and RFC 9457 `ProblemDetail` responses.
* **Zero Runtime Reflection**: Both programmatic (`MediaCodec<T>`, `ConfigReader<T>`, `RowMapper<T>`, `Validator<T>`, `RecordMapper<S, T>`) and AOT (`kestrel-aot-core`) modes operate with zero runtime reflection and zero `ServiceLoader` lookups.
* **Compile-Time Guardrails**: Architectural boundaries, virtual-thread hygiene, null-safety (`@NullMarked`), routing conflicts, `@Valid` usage, and DTO/persistence separation are checked at compile time rather than failing at runtime.

---

## 2. Core Architecture & Pillars

### Pillar 1: Virtual Threads First (Java 25 LTS)
* **Helidon Níma SE Engine**: Each incoming HTTP connection and request executes on a lightweight Java 25 virtual thread via Helidon `4.5.7` SE.
* **Pinning-Free Concurrency & Context Propagation**:
  * JEP 491 eliminates `synchronized` carrier-thread pinning; ArchUnit and `AppHygieneAotExtension` forbid `synchronized` methods, `ThreadLocal`, and legacy multi-thread pools across framework and user beans.
  * Request tracing (`TraceContext.CURRENT`) and authentication (`SecurityContext.CURRENT`) use finalized Java 25 `ScopedValue` bindings.
  * Zero-preview `TaskScope` (`io.kestrel.concurrency`) provides structured parallel fan-out/fan-in (`all`, `race`, bounded `mapAll`) with fail-fast cancellation, guaranteed thread joining, and automatic `TraceContext` propagation.
* **Cloud-Native Target (Project Leyden)**: Kestrel targets Java 25 Project Leyden AOT Cache (`-XX:AOTCacheOutput` / `-XX:AOTCache`) and Compact Object Headers (`-XX:+UseCompactObjectHeaders`) for fast startup and low RSS while preserving full C2 JIT peak throughput and JFR diagnostics.

### Pillar 2: Facade Integrity & Zero Reflection
* **Hard Server & Library Boundary**: Public APIs expose only `io.kestrel.*` types (`KestrelRequest`, `KestrelResponse`, `Response<T>`, `ProblemDetail`, `MediaCodec<T>`). Underlying Helidon and Avaje types never leak into public signatures (`FacadeIntegrityArchTest`).
* **Unified Media (`MediaCodec<T>`)**: `@io.kestrel.json.Json` triggers compile-time Avaje JsonB `3.16` adapter generation (`JsonCodec<T>`). Both programmatic and AOT modes share the same zero-reflection codec contract.
* **Strict Layer Separation**: `@PersistenceMarker` (`@RowMapped`, `@Table`) and `@MediaMarker` (`@Json`) cannot be mixed on the same DTO (`BoundaryValidationAotExtension`), keeping database schemas decoupled from HTTP wire contracts via `RecordMapper<S, T>` (`@Mapper`).

### Pillar 3: Symmetrical Triple-Module AOT Architecture
Every feature extension follows a strict **Triple-Module** pattern enforced by `ModuleSymmetryArchTest`:
* **`kestrel-aot-(media|features)-<name>-api`**: Retention-minimal, library-agnostic metadata annotations.
* **`kestrel-aot-(media|features)-<name>`**: Compile-time `KestrelAotExtension` processors validating inputs and emitting direct JavaPoet calls (no reflection, no runtime lookups).
* **`kestrel-(media|features)-<name>`**: Zero-reflection programmatic runtime usable standalone without any AOT processor.

`kestrel-aot-core` wires `@Singleton` / `@Factory` / `@Bean` dependencies into a flat topological graph (`BeanGraphPlanner`), registers `LifecycleComponent` / `AutoCloseable` instances for reverse-order shutdown, generates pattern-matching `ExceptionMapper`s, and emits `<App>_AotApplication implements KestrelApplication`.

---

## 3. Security Architecture

* **Tier 0 Core Defaults**: Path-normalized `StaticFiles` traversal protection, strict Helidon HTTP/1.1 & HTTP/2 parsing, and secure default headers (`X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`).
* **Tier 1 Zero-Reflection Security (`kestrel-features-security`)**: Stateless JWT/JWKS authentication (`HS256`/`RS256`/`ES256`/`EdDSA`), `ScopedValue<Principal>` `SecurityContext`, RBAC (`@Authenticated`, `@RolesAllowed`), fine-grained wildcard permissions (`@RequiresPermission`), custom policies (`@Authorize`), and immutable CORS (`kestrel-features-cors` / `@Cors`).

---

## 4. Module Ecosystem (50 Modules)

* **Core Stack**: `kestrel-core` (HTTP facade, `TaskScope`, `Config`, `ProblemDetail`, `TraceContext`, `LifecycleComponent`), `kestrel-aot-core-api`, `kestrel-aot-core`
* **Media**: `kestrel-media-json`, `kestrel-aot-media-json-api`, `kestrel-aot-media-json`
* **Features (Triple-Modules)**:
  * **Config**: `kestrel-features-config`, `kestrel-aot-features-config(-api)` (`DynamicConfig`, YAML, Kubernetes ConfigMap/Secret watch, `@ConfigSource`, live `ConfigRef<T>`)
  * **CORS**: `kestrel-features-cors`, `kestrel-aot-features-cors(-api)` (`Cors`, `@Cors`)
  * **HTTP Client**: `kestrel-features-http-client`, `kestrel-aot-features-http-client(-api)` (`KestrelHttpClient`, `@HttpClient`)
  * **JDBC**: `kestrel-features-jdbc`, `kestrel-aot-features-jdbc(-api)` (HikariCP facade, `@RowMapped`, `@Repository`, `CrudRepository`, `SqlGuard`)
  * **Mapping**: `kestrel-features-mapping`, `kestrel-aot-features-mapping(-api)` (`RecordMapper<S, T>`, `@Mapper`, `@Mapping`)
  * **Observability**: `kestrel-features-observability`, `kestrel-aot-features-observability(-api)` (`Observability`, `HealthCheck`, `@Observe`, `@HealthCheck`)
  * **OpenAPI 3.1**: `kestrel-features-openapi`, `kestrel-aot-features-openapi(-api)` (`OpenApi`, `OpenApiDocument`, `/openapi.json`, `/openapi.yaml`, `@OpenApi`, `@Operation`, `@Schema`)
  * **Scheduling**: `kestrel-features-scheduling`, `kestrel-aot-features-scheduling(-api)` (`Scheduler`, `CronExpression`, `OverlapPolicy`, `SchedulerHealthCheck`, `@Scheduled`)
  * **Security**: `kestrel-features-security`, `kestrel-aot-features-security(-api)` (`JwtAuthenticator`, `SecurityContext`, `@Authenticated`, `@RolesAllowed`, `@RequiresPermission`, `@Authorize`)
  * **Static Files**: `kestrel-features-static-files`, `kestrel-aot-features-static-files(-api)` (`StaticFiles`, `@StaticFiles`)
  * **Validation**: `kestrel-features-validation`, `kestrel-aot-features-validation(-api)` (`Validator<T>`, `@Valid`, constraint annotations)
* **Distribution Packaging**: `kestrel-bom`, `kestrel-aot-processors`, `kestrel-starter-web`, `kestrel-starter-aot-web`
* **Testing, Examples & Guardrails**: `kestrel-testing` (`@KestrelTest`, `KestrelGuardrails`), `kestrel-aot-testing` (`@KestrelAotTest`, `@MockBean`), `kestrel-example`, `kestrel-aot-example`, `kestrel-performance-tests`, `kestrel-architecture-tests`

---

## 5. Deliberate Trade-Offs

* **Build Time over Startup Time**: Compile-time AOT validation and code generation keep runtime startup and memory footprint minimal.
* **Blocking over Reactive**: Synchronous virtual-thread code is easier to write, profile, and debug than reactive pipelines (`Flux` / `Mono`).
* **Project Leyden over GraalVM Native Image**: Java 25 AOT Cache + Compact Object Headers meet Kestrel's cloud-native startup and RSS goals while retaining full C2 JIT peak performance and JFR diagnostics.
* **Explicit Codecs over Runtime Reflection**: Explicit `MediaCodec<T>`, `RowMapper<T>`, and `ConfigReader<T>` eliminate hidden runtime reflection across both programmatic and AOT modes.
