# Feature: Ecosystem Expansion & Native Image Hardening

## Vision
Expand the Kestrel ecosystem with high-performance database integrations and ensure seamless compatibility with GraalVM Native Image for ultra-low memory footprints and instant startup in cloud-native environments.

## Technical Rationale
To be a complete microservices framework, Kestrel needs a data access layer that doesn't compromise on its architectural rules. This phase introduces a JDBC wrapper specifically designed for virtual threads (avoiding OS thread pinning) and optimizes the framework for static analysis by GraalVM.

## Specification

### 1. Virtual-Thread-Native JDBC
Standard JDBC drivers often use `synchronized` blocks that pin virtual threads to carrier threads. This module provides:
*   **Pinning-Aware Pool**: A connection pool that minimizes synchronization.
*   **Zero-Reflection Row Mappers**: Use generated code to map `ResultSet` to records.
```java
List<Product> products = db.query("SELECT * FROM products", PRODUCT_ROW_MAPPER);
```

### 2. Native Image Automation
Leverage the "Direct Invocation" pattern from Phase 4 to minimize the need for `reflect-config.json`.
*   **Automated Metadata**: Generate reachability metadata for common 3rd party libraries.
*   **AOT Static Initialization**: Pre-compute as much state as possible during the build process.

## Implementation Plan
1.  **JDBC Module**: Create `kestrel-media-jdbc` with a functional API for database access.
2.  **Row Mapping Extension**: Implement an AOT extension to generate row mappers for any record annotated with `@Entity` or `@Json`.
3.  **Native Hardening**: Update the project to include GraalVM reachability metadata for Helidon and Avaje internals.
4.  **Performance Suite**: Profile the JDBC implementation under extreme concurrency (10k+ virtual threads) to verify zero-pinning.
