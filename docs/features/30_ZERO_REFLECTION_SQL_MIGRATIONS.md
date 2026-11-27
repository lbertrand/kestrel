# Phase 30: Zero-Reflection SQL Migrations

## 1. Vision

Production JDBC services should not require ad-hoc `CREATE TABLE IF NOT EXISTS` statements inside `@Factory` startup code, nor should they pull in heavy reflection- and classpath-scanning-based migration tools (such as Flyway or Liquibase) that slow down startup and bloat Project Leyden AOT caches.

Phase 30 brings Flyway-style versioned schema migrations to Kestrel with **zero runtime reflection, zero runtime classpath scanning, and fail-fast compile-time SQL discovery**.

---

## 2. Technical Rationale

* **Zero Runtime Classpath Scanning**: Traditional migration engines scan JAR resources at boot using reflection and URLClassLoader traversal. In AOT mode, Kestrel's processor discovers `V<version>__<description>.sql` files via `StandardLocation.CLASS_OUTPUT` / source resources at **compile time**, validates naming/uniqueness/non-empty SQL, computes SHA-256 checksums, and emits direct `DatabaseMigrations.builder().add(...)` wiring into `<App>_AotApplication`.
* **Programmatic Parity**: Programmatic users register migrations explicitly via `DatabaseMigrations.builder().add(Migration.of(1, "init", sql))` or `DatabaseMigrations.fromResources(...)` (explicit paths, no package scanning) and attach them to `Database` or run `migrations.migrate(database)` directly.
* **Startup Ordering**: Because `Database` implements `LifecycleComponent`, migrations run automatically during `Database.start()` — **before** HTTP routes, repositories, health checks, or `@Scheduled` background tasks execute.
* **Concurrency & Integrity Safety**:
  * Each pending migration executes inside a single `Transaction` (`database.transaction(...)`) alongside its insert into `kestrel_schema_history`.
  * Applied migrations are verified by version + SHA-256 checksum; any out-of-order edit to an already-applied migration fails fast on startup with `MigrationException` (`DatabaseException` subclass).
  * History table creation uses a portable SQL DDL compatible with H2 and PostgreSQL (`VARCHAR`, `BIGINT`, `TIMESTAMP`, `PRIMARY KEY`).

---

## 3. Specification

### 3.1 Programmatic API (`kestrel-features-jdbc` — `io.kestrel.jdbc`)
* **`Migration` (immutable record)**:
  * `int version` (`>= 1`), `String description` (non-blank), `String sql` (non-blank), `String checksum` (hex SHA-256 computed deterministically over normalized LF line endings).
  * Factories: `Migration.of(int version, String description, String sql)` and `Migration.fromClasspath(int version, String description, String resourcePath)`.
* **`MigrationResult` (immutable record)**:
  * `int appliedCount`, `int alreadyAppliedCount`, `int currentVersion`, `List<AppliedMigration> applied` (where `AppliedMigration(int version, String description, String checksum, Duration executionTime)`).
* **`MigrationException extends DatabaseException`**:
  * Thrown on checksum mismatch, duplicate version, non-positive version, blank/invalid SQL, or SQL execution failure.
* **`DatabaseMigrations` (immutable `final` class)**:
  * `DatabaseMigrations.builder()` with `.add(Migration)`, `.add(int version, String description, String sql)`, `.tableName(String)` (default `"kestrel_schema_history"`), `.baselineOnEmpty(boolean)`, `.build()`.
  * `MigrationResult migrate(Database database)`: creates history table if absent, locks/reads applied rows ordered by `version`, verifies checksums of all previously applied versions, applies any pending migrations in ascending version order inside transactions, and returns `MigrationResult`.
  * `List<Migration> migrations()` (sorted immutable view).
* **`DatabaseConfig` / `Database` Integration**:
  * `DatabaseConfig.Builder.migrations(DatabaseMigrations)` attaches migrations so `Database.start()` runs `migrations.migrate(this)` automatically on startup.

### 3.2 AOT API & Processor (`kestrel-aot-features-jdbc-api` & `kestrel-aot-features-jdbc`)
* **`@Migrations` (`io.kestrel.aot.jdbc.Migrations`)**:
  * `@Retention(RetentionPolicy.CLASS)`, `@Target(ElementType.TYPE)` (placed on `@Kestrel` application class or `@Factory` database provider).
  * Attributes:
    * `String location() default "db/migrations"` — classpath resource directory scanned at compile time.
    * `String tableName() default "kestrel_schema_history"` — schema history table name.
* **File Naming Convention**:
  * `V<digits>__<description_with_underscores>.sql` (e.g., `V1__create_notes_table.sql`, `V2__add_notes_index.sql`).
* **Compile-Time Validation (`MigrationsAotExtension` / `JdbcAotExtension`)**:
  * Rejects invalid version numbers (`<= 0` or non-numeric), duplicate version numbers, empty SQL files, invalid filenames, and missing `Database` bean when `@Migrations` is declared.
  * Emits zero-reflection `DatabaseMigrations.builder()...` code directly into `<App>_AotApplication` and hooks it to run on startup right after `Database` instantiation / `start()`.

---

## 4. Implementation Plan

1. Add `Migration`, `MigrationResult`, `MigrationException`, and `DatabaseMigrations` (+ `DatabaseConfig` / `Database.start()` integration) in `kestrel-features-jdbc`, with full H2/checksum/rollback/failure unit & integration tests and `>= 85%` Pitest coverage.
2. Add `@Migrations` to `kestrel-aot-features-jdbc-api` and compile-time SQL discovery/validation/codegen to `kestrel-aot-features-jdbc` with `compile-testing` tests.
3. Update `kestrel-aot-example` (`DatabaseFactory` + `db/migrations/V1__create_notes.sql`) to replace manual DDL in `DatabaseFactory` with `@Migrations`.
4. Verify with Spotless, full reactor `./mvnw clean verify`, and Pitest on `kestrel-features-jdbc`.
