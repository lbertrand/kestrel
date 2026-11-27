# Phase 33: Advanced JDBC — Primary/Reader Pools, Ambient Transactions & Qualified Beans

## 1. Vision

Real-world data-intensive services routinely outgrow a single unnamed `Database` pool with manual `Transaction` passing:
1. Read-heavy workloads route `SELECT` queries to **read replicas** while keeping writes and transactions on the **primary writer pool** (with read-your-own-writes guarantees).
2. Multi-repository business operations want **ambient transaction participation** across repositories without passing `Transaction tx` through every service layer — while keeping transaction scopes **short, explicit, and proxy-free**.
3. Multi-database services need **qualified `@Named` beans** (`@Named("orders")`, `@Named("analytics")`) wired deterministically at compile time.

---

## 2. Technical Rationale

* **Why Kestrel Deliberately Does NOT Provide `@Transactional`**:
  * **Route-level `@Transactional` is dangerous under virtual threads**: With thousands of concurrent virtual threads sharing a bounded HikariCP pool, holding a DB connection across request parsing, outbound HTTP calls/retries, or JSON serialization causes rapid **connection-pool starvation**. Transactions must stay short and tightly scoped around database statements only.
  * **Service-level `@Transactional` requires runtime proxies**: Proxy-based AOP breaks `final` classes, silently fails on `this.selfCall()`, and hides transaction boundaries.
  * **Short, Explicit `ScopedValue` Transactions**: Instead of annotations or proxies, `Database.inTransaction(() -> ...)` binds the active `JdbcTransaction` in a Java 25 `ScopedValue` (zero `ThreadLocal` leakage on virtual threads). Transaction boundaries stay visually explicit around the exact DB calls, while every `@Repository` call inside the lambda automatically shares the same connection without passing `tx` everywhere.
* **Primary / Read-Replica Pool Routing**:
  * Passing both `writerConfig` and `readerConfig` (or configuring `db.reader.*` under `Database.fromConfig(config, "db")`) keeps a single `Database` facade for repositories while automatically sending standalone reads (`query`, `queryOne`) to the read-only replica pool and keeping writes + transactions on the writer pool.
  * When an active write transaction is bound on the current `ScopedValue`, reads automatically stay on the writer transaction connection to preserve read-your-own-writes consistency.
* **Compile-Time `@Named` Qualifiers**:
  * Adding `@Named("...")` resolution to `BeanGraphPlanner` (`kestrel-aot-core`) enables unambiguous multi-`Database` and multi-`KestrelHttpClient` injection with zero runtime lookup overhead.

---

## 3. Specification

### 3.1 Primary / Reader Pool Routing (`kestrel-features-jdbc` — `io.kestrel.jdbc`)
* **`Database` Factories**:
  * `Database.create(DatabaseConfig writerConfig, DatabaseConfig readerConfig)`: opens separate writer and reader HikariCP pools (enforcing `readOnly(true)` on the reader config).
  * `Database.fromConfig(Config config, String prefix)`: if `prefix + ".reader.url"` is present, builds the reader pool automatically alongside the writer pool (inheriting credentials from `prefix` unless overridden under `prefix + ".reader"`).
* **Routing Semantics**:
  * `query(...)`, `queryOne(...)`: route to the **reader** pool when present and outside a write transaction; otherwise route to the **writer** (or active `Transaction`).
  * `update(...)`, `insertAndReturnKey(...)`, `batchUpdate(...)`, `execute(...)`, `inTransaction(...)`: always route to the **writer** pool.
  * `database.writer()` returns a `QueryOperations` view pinned strictly to the primary writer pool (escape hatch when a read must bypass replica lag).
  * `DatabaseHealthCheck` probes both writer and reader pools when a reader pool is configured, and `Database.stop(Duration)` / `close()` shuts down both pools cleanly.

### 3.2 `ScopedValue` Ambient Transactions (`kestrel-features-jdbc` — `io.kestrel.jdbc`)
* **Programmatic Overloads on `Database`**:
  * `<T> T inTransaction(Supplier<T> work)` and `void inTransactionVoid(Runnable work)` bind the active `JdbcTransaction` to `TransactionContext` (`ScopedValue<JdbcTransaction>`).
  * `<T> T inTransactionReadOnly(Supplier<T> work)` and `void inTransactionReadOnlyVoid(Runnable work)` execute inside a read-only transaction (using the reader pool if configured, with `conn.setReadOnly(true)`).
  * Nested `inTransaction(...)` calls inside an already bound scope join the outer transaction rather than opening a second connection (throwing `DatabaseException` if a write transaction is attempted inside an active `readOnly` transaction).
  * `Database.query` / `update` / `insertAndReturnKey` / `batchUpdate` check `TransactionContext` and reuse the active transaction connection for that `Database` when present; generated `@Repository` implementations require zero signature changes. Existing `inTransaction(Function<Transaction, T>)` remains supported.

### 3.3 Compile-Time `@Named` Bean Qualifiers (`kestrel-aot-core-api`, `kestrel-aot-core`, `kestrel-aot-features-jdbc-api`, `kestrel-aot-features-jdbc`)
* **`@Named("...")` (`io.kestrel.aot.annotations.Named`)**:
  * Supported on `@Singleton` classes, `@Bean` factory methods, constructor/`@Bean` parameters, and route controllers.
  * `BeanGraphPlanner` matches qualified parameters to the exact `@Named` producer at compile time (reporting clear compile errors for missing or duplicate qualified names).
* **`@Repository(database = "...")`**:
  * Optional `database` attribute on `@Repository` instructing `RepositoryClassGenerator` to emit `@Named("...")` on the generated `*_Impl(Database db)` constructor parameter.

---

## 4. Implementation Plan

1. Add `TransactionContext` (`ScopedValue`-backed), `Supplier`/`Runnable` `inTransaction` & `inTransactionReadOnly` overloads, primary/reader pool routing (`Database.create(writer, reader)`, `db.reader.*` config, `database.writer()`), and dual-pool health/shutdown in `kestrel-features-jdbc`.
2. Add `@Named` (`kestrel-aot-core-api`) and qualified bean resolution in `BeanGraphPlanner` / `BeanWiringExtension` (`kestrel-aot-core`) with cycle/missing/duplicate tests.
3. Add `@Repository(database = ...)` to `kestrel-aot-features-jdbc-api` and emit `@Named("...")` in `RepositoryClassGenerator` (`kestrel-aot-features-jdbc`).
4. Verify with Spotless, full reactor `./mvnw clean verify`, and Pitest (`>= 85%`) on `kestrel-features-jdbc` and `kestrel-aot-core`.
