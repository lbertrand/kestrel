# Feature: Ecosystem Expansion & Cloud-Native Hardening

## Vision
Expand the Kestrel ecosystem with high-performance, zero-reflection database integrations and optimize cloud-native startup, warmup, and memory footprint for **Java 25 LTS** via Project Leyden and optional GraalVM Native Image support.

## Technical Rationale
To be a complete microservices framework, Kestrel needs a data access layer that honors its zero-reflection and programmatic-first principles without fighting modern JVM concurrency. With **JEP 491** (standard in Java 25 LTS), virtual threads unmount cleanly inside `synchronized` monitors—eliminating the legacy carrier-pinning problem in standard JDBC drivers and connection pools like HikariCP. Meanwhile, **Project Leyden** (JEPs 514 & 515) and **Compact Object Headers** (JEP 519) in Java 25 allow HotSpot deployments to achieve rapid startup, warm JIT profiles, and reduced heap usage with zero closed-world metadata overhead.

## Specification

### 1. Virtual-Thread-Friendly JDBC (`kestrel-media-jdbc` / `kestrel-aot-jdbc`)
Because JEP 491 eliminates `synchronized`-based carrier pinning on Java 25+, Kestrel standardizes on **HikariCP** paired with explicit backpressure/pool-saturation tuning and zero-reflection record mapping—no custom connection pool rewrite is needed:
*   **Pool Saturation & Backpressure**: Tuned HikariCP defaults and virtual-thread-friendly timeouts so high request concurrency degrades gracefully under connection limits without `ThreadLocal` leaks.
*   **Zero-Reflection Row Mappers**: Programmatic `RowMapper<T>` functional interfaces, with an AOT extension generating direct `ResultSet` -> `record` mapper constants (`PRODUCT_ROW_MAPPER`) that avoid reflection.
```java
List<Product> products = db.query("SELECT * FROM products", PRODUCT_ROW_MAPPER);
```

### 2. Cloud-Native Startup: Project Leyden First, Native Image Optional
*   **Tier 1 — Java 25 Project Leyden AOT Cache & Compact Object Headers**: Primary cloud-native deployment target using single-step AOT cache training (`-XX:AOTCacheOutput=app.aot` / `-XX:AOTCache=app.aot`) and `-XX:+UseCompactObjectHeaders`. Delivers fast startup and warmup while retaining full C2 JIT peak throughput, JFR diagnostics, and zero `reflect-config.json` friction.
*   **Tier 2 — GraalVM Native Image (Optional)**: Supported for scale-to-zero / ultra-low-RSS workloads. Kestrel's direct-invocation AOT code and `MediaCodec<T>` model minimize user DTO metadata, scoping reachability metadata strictly to underlying Helidon Níma internals.

## Implementation Plan
1.  **JDBC Module**: Create `kestrel-media-jdbc` wrapping HikariCP with a functional, zero-reflection `RowMapper<T>` query API and pool-saturation guardrails.
2.  **Row Mapping Extension**: Implement an AOT extension (`kestrel-aot-jdbc`) generating static `RowMapper<T>` implementations for annotated records (`@Entity` / `@Json`).
3.  **Leyden & Compact Headers Baseline**: Add Maven/runtime profiles and `kestrel-performance-tests` benchmarks comparing baseline HotSpot vs. Java 25 Leyden AOT Cache + Compact Object Headers.
4.  **Native Image Hardening (Optional Tier 2)**: Provide GraalVM reachability metadata for Helidon Níma internals and verify zero-reflection DTO execution in native binaries.
