# Feature: Zero-Reflection Virtual-Thread JDBC

## Vision
Provide a high-performance, virtual-thread-friendly JDBC data access layer built on HikariCP and zero-reflection `RowMapper<T>` code generation, honoring Kestrel's Programmatic-First, Facade Integrity, and Triple-Module principles.

## Technical Rationale
With **JEP 491** (standard in Java 25 LTS), virtual threads unmount cleanly inside `synchronized` monitors—eliminating legacy carrier-pinning in standard JDBC drivers and HikariCP. Rather than rewriting a custom connection pool or introducing a reflection-heavy ORM, Kestrel wraps **HikariCP** with virtual-thread-safe pool saturation defaults, `LifecycleComponent` / `AutoCloseable` shutdown integration, and compile-time `ResultSet` -> `record` row mappers (`PRODUCT_ROW_MAPPER`) with zero runtime reflection.

## Specification

### 1. Runtime Module (`kestrel-features-jdbc`)
*   **Library-Agnostic Facade**: Expose `io.kestrel.jdbc.Database` and `io.kestrel.jdbc.DatabaseConfig` without leaking `com.zaxxer.hikari.*` types on public signatures.
*   **Lifecycle & Pool Guardrails**:
    *   `Database` implements `LifecycleComponent` and `AutoCloseable`, integrating automatically with `builder.addComponent(...)` and Phase 8 `@Singleton` / `@Bean` lifecycle wiring.
    *   Tuned HikariCP defaults for high-concurrency virtual-thread services (bounded pool size, explicit connection timeout, leak detection threshold) so database saturation degrades cleanly with backpressure.
*   **Zero-Reflection Query API**:
    *   Functional `RowMapper<T>` (`T map(Row row)` / `ResultSet` wrapper) and `Row` accessor facade:
    ```java
    List<Product> products = db.query("SELECT id, name, price FROM products", PRODUCT_ROW_MAPPER);
    Optional<Product> one = db.queryOne("SELECT id, name, price FROM products WHERE id = ?", PRODUCT_ROW_MAPPER, id);
    int updated = db.update("UPDATE products SET price = ? WHERE id = ?", price, id);
    db.inTransaction(tx -> ...);
    ```
*   **Health Integration**: Provide a built-in `HealthCheck` helper (`db.healthCheck()`) compatible with `kestrel-features-observability`.

### 2. Metadata API (`kestrel-aot-features-jdbc-api`)
*   `@RowMapped` (`@Target(TYPE)`) for records/DTOs and `@Column("col_name")` (`@Target(RECORD_COMPONENT | PARAMETER)`) for explicit column overrides (defaulting to snake_case conversion of component names).

### 3. AOT Processor (`kestrel-aot-features-jdbc`)
*   Compile-time APT processor generating `<Record>_RowMapper implements RowMapper<Record>` with a `public static final INSTANCE` and direct typed `Row` reads (`row.getLong("id")`, `row.getString("name")`, `row.getDouble("price")`, `row.getInstant(...)`, etc.)—zero reflection and zero runtime lookups.

## Implementation Plan
1.  **Runtime (`kestrel-features-jdbc`)**: Implement `Database`, `DatabaseConfig`, `Row`, `RowMapper<T>`, `Transaction`, and HikariCP lifecycle/health integration with unit & H2/SQLite integration tests.
2.  **Metadata & AOT (`kestrel-aot-features-jdbc-api` & `kestrel-aot-features-jdbc`)**: Implement `@RowMapped`, `@Column`, and compile-time `*_RowMapper` generation with `compile-testing` verification.
3.  **Example Integration**: Demonstrate shared `@Bean Database` + `*_RowMapper` + `HealthCheck` wiring across `kestrel-example` and `kestrel-aot-example`.
4.  **Verification**: Verify 90%+ line / 80%+ complexity coverage and virtual-thread concurrency under bounded pool limits.
