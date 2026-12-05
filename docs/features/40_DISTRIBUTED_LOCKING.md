# Phase 40: Distributed Locking (Triple-Module)

## 1. Vision

When running multiple replicas of a Kestrel service in Kubernetes, background `@Scheduled` jobs (Phase 29), maintenance tasks, and singleton coordinators run concurrently on every pod unless coordinated by a distributed lease lock. Ad-hoc `SETNX` or SQL lock tables often omit lease TTLs (causing permanent deadlocks on pod crash) or lack monotonic fencing tokens to prevent split-brain writes after GC/network pauses.

Phase 40 provides a **symmetrical Triple-Module (`kestrel-features-locks`, `kestrel-aot-features-locks-api`, `kestrel-aot-features-locks`)** with lease-based distributed locks, monotonic fencing tokens, automatic background lease renewal, and compile-time `@DistributedLock` AOT wiring.

---

## 2. Technical Rationale

* **Zero-Reflection `LockManager` SPI**: Ships a lock-free CAS `InMemoryLockManager` (for single-instance / deterministic `Clock` tests) and an optional `JdbcLockManager` (`kestrel-features-jdbc` `<optional>true</optional>`) backed by `Database` with atomic lease takeover after `expires_at_millis` and monotonically increasing `fencing_token` values.
* **Automatic Lease Renewal & Clean Release**: `withLock(name, lease, work)` acquires a `LockLease`, optionally schedules background renewal via `Scheduler` (`kestrel-features-scheduling`) at `lease / 3` intervals while long work executes on virtual threads, and always releases in `finally`.
* **Seamless `@Scheduled` & `@Singleton` AOT Integration**: `@DistributedLock` on `@Singleton` methods or `@Scheduled` tasks validates attributes at compile time, resolves `LockManager` via `BeanWiringContext.resolveOptional(...)` (defaulting to `InMemoryLockManager`), and wraps execution directly with zero proxies or runtime reflection.

---

## 3. Specification

### 3.1 Runtime (`kestrel-features-locks` — `io.kestrel.locks`)
* **`LockLease` (immutable record)**: `String name`, `String ownerId`, `long fencingToken`, `Instant expiresAt`.
* **`LockBusyException` (`RuntimeException`)**: Thrown when a lock cannot be acquired within `waitTimeout`.
* **`LockManager` SPI**:
  * `Optional<LockLease> tryAcquire(String name, Duration lease)`
  * `LockLease acquire(String name, Duration lease, Duration waitTimeout)`
  * `boolean renew(LockLease lease, Duration extension)`
  * `void release(LockLease lease)`
  * `<T> T withLock(String name, Duration lease, Duration waitTimeout, Supplier<T> work)`
  * `<T> Optional<T> tryWithLock(String name, Duration lease, Supplier<T> work)`
* **Implementations**: `InMemoryLockManager` (CAS + `Clock`), `JdbcLockManager` (optional `Database`-backed table `kestrel_locks`), and optional `LockHealthCheck` (`kestrel-features-observability` `<optional>true</optional>`).

### 3.2 AOT API & Processor (`kestrel-aot-features-locks-api` & `kestrel-aot-features-locks`)
* **`@DistributedLock` (`io.kestrel.aot.locks.DistributedLock`)**:
  * `@Target(ElementType.METHOD)`, `@Retention(RetentionPolicy.CLASS)`.
  * Attributes: `String name()`, `String lease() default "PT30S"`, `String waitTimeout() default "PT0S"`, `BusyPolicy onBusy() default BusyPolicy.SKIP` (`SKIP`, `THROW`).
* **Compile-Time Validation (`LocksAotExtension`)**:
  * Rejects blank/duplicate invalid lock `name`, non-positive `lease`, negative `waitTimeout`, `private`/`static` methods, or non-`@Singleton` owners.
  * Emits direct `LockManager.tryWithLock(...)` / `withLock(...)` wrappers in generated `@Singleton` delegates or `@Scheduled` task lambdas.

---

## 4. Implementation Plan

1. Create `kestrel-features-locks` (`LockLease`, `LockManager`, `LockBusyException`, `InMemoryLockManager`, optional `JdbcLockManager`, optional `LockHealthCheck`) with deterministic `Clock` and H2 integration tests (`>= 85%` Pitest).
2. Create `kestrel-aot-features-locks-api` (`@DistributedLock`, `BusyPolicy`) and `kestrel-aot-features-locks` (`LocksAotExtension`) with `compile-testing` verification.
3. Wire all 3 modules into `pom.xml`, `kestrel-bom`, `kestrel-aot-processors`, and `kestrel-architecture-tests`.
4. Verify with Spotless, full reactor `./mvnw clean verify`, and Pitest.
