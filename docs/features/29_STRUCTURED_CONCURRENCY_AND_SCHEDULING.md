# Phase 29: Java 25 Structured Concurrency & Background Scheduling

## 1. Vision

Java 25 LTS gives Kestrel finalized Virtual Threads (with JEP 491 pinning-free `synchronized` monitors) and finalized `ScopedValue`. However, backend services still need two critical concurrency primitives that work cleanly out of the box without preview flags or third-party scheduling frameworks:

1. **Structured Concurrency (`TaskScope`)**: Safe, ergonomic parallel fan-out/fan-in inside HTTP handlers (e.g., querying a database while calling multiple outbound HTTP services concurrently) with fail-fast cancellation, deadlines, bounded concurrency, automatic `TraceContext` propagation, and zero leaked/orphan virtual threads.
2. **Background Scheduling (`Scheduler` + `@Scheduled`)**: Virtual-thread-native recurring and cron background jobs with lifecycle integration (`LifecycleComponent`), overlap protection, fresh `TraceContext` per execution, deterministic testability, optional `HealthCheck` integration, and zero-reflection compile-time AOT wiring.

---

## 2. Technical Rationale

### Why a Zero-Preview Structured Concurrency Facade on Java 25 LTS
- In Java 25 LTS, `java.util.concurrent.StructuredTaskScope` (JEP 505, 5th Preview) still requires `--enable-preview` at both compile time and runtime. Forcing `--enable-preview` breaks standard Java 25 production deployments and library consumers.
- Virtual Threads (`Thread.ofVirtual()`) and `ScopedValue` are **100% finalized** in Java 25 LTS.
- By placing Kestrel's `TaskScope` in `kestrel-core` (`io.kestrel.concurrency`), every handler gains true structured concurrency semantics today (fail-fast sibling interruption, race/first-success, bounded `mapAll`, deadline enforcement, guaranteed join on `close()`, and explicit `ScopedValue` propagation) with zero preview flags and zero extra dependencies. When JEP 505 finalizes in a future LTS, the internal implementation can adopt it without breaking any public Kestrel API.

### Why a Triple-Module for Background Scheduling
- Following Kestrel's **Absolute Symmetrical Modularity** (`ModuleSymmetryArchTest`), background scheduling is packaged as:
  - `kestrel-features-scheduling` (`io.kestrel.scheduling`): Programmatic `Scheduler`, `CronExpression`, `OverlapPolicy`, `TaskStats`, and `SchedulerHealthCheck`.
  - `kestrel-aot-features-scheduling-api` (`io.kestrel.aot.scheduling`): `@Scheduled` metadata annotation.
  - `kestrel-aot-features-scheduling` (`io.kestrel.aot.features.scheduling`): `ScheduledAotExtension` for compile-time validation and direct zero-reflection wiring into `<App>_AotApplication`.
- A single daemon timer thread (`Executors.newSingleThreadScheduledExecutor`) triggers lightweight dispatches onto dedicated virtual threads (`Thread.ofVirtual()`), keeping compliance with `ThreadSafetyAndVirtualThreadArchTest` (no legacy multi-thread pools, no `ThreadLocal`, no `synchronized` methods) and never running user code on the timer thread.
- `kestrel-features-observability` is declared `<optional>true</optional>` in `kestrel-features-scheduling`, matching `DatabaseHealthCheck` in `kestrel-features-jdbc`: `Scheduler` stays dependency-free while `SchedulerHealthCheck.of(scheduler)` provides a one-line health probe when observability is present.

---

## 3. Specification

### 3.1 Structured Concurrency (`io.kestrel.concurrency`)
- **`TaskScope`** (`implements AutoCloseable`):
  - Factories: `TaskScope.allOrFail()`, `TaskScope.allOrFail(Duration timeout)`, `TaskScope.firstSuccess()`, `TaskScope.firstSuccess(Duration timeout)`.
  - Context propagation: `TraceContext.CURRENT` is automatically captured at scope creation and rebound on every forked virtual thread. Additional `ScopedValue<V>` instances (such as `SecurityContext.CURRENT`) can be forwarded via `scope.inherit(ScopedValue<V>)` before the first `fork`.
  - Scoped execution: `<T> Subtask<T> fork(Callable<T> task)`, `TaskScope join()`, `void close()`. `join()` and `close()` guarantee all spawned virtual threads are cancelled (if still running) and joined before returning.
  - Typed fan-out/fan-in helpers:
    - `TaskScope.all(Callable<A>, Callable<B>)` / `all(Duration, ...)` -> `TaskScope.Tuple2<A, B>`
    - `TaskScope.all(Callable<A>, Callable<B>, Callable<C>)` / `all(Duration, ...)` -> `TaskScope.Tuple3<A, B, C>`
    - `TaskScope.all(Callable<A>, Callable<B>, Callable<C>, Callable<D>)` / `all(Duration, ...)` -> `TaskScope.Tuple4<A, B, C, D>`
    - `TaskScope.race(List<Callable<T>>)` / `race(Duration, List<Callable<T>>)` -> `T`
    - `TaskScope.mapAll(List<T> items, int maxConcurrency, ThrowingFunction<T, R> mapper)` / `mapAll(List<T>, int, Duration, ThrowingFunction<T, R>)` -> `List<R>`
- **`Subtask<T>`**: `State` (`RUNNING`, `SUCCESS`, `FAILED`, `CANCELLED`), `state()`, `get()`, `exception()`.
- **Exceptions**: `ScopeException` (`RuntimeException`) and `ScopeTimeoutException extends ScopeException` (`timeout()`). `RuntimeException` and `Error` thrown by subtasks propagate directly so Kestrel's `ExceptionMapper` handles domain exceptions transparently.

### 3.2 Background Scheduling (`io.kestrel.scheduling`)
- **`Scheduler`** (`implements LifecycleComponent, AutoCloseable`):
  - `Scheduler.builder()` with `.every(name, interval, action)`, `.fixedDelay(name, delay, action)`, `.cron(name, expr, action)`, `.cron(name, expr, zone, action)`, `.task(name, Consumer<TaskConfigurator>)`, `.clock(Clock)`, `.build()`.
  - Every run executes inside a fresh `ScopedValue.where(TraceContext.CURRENT, TraceContext.create())` scope on a named virtual thread.
  - `OverlapPolicy`: `SKIP_IF_RUNNING` (default) and `ALLOW_CONCURRENT`.
  - Uncaught exceptions are caught, logged via `System.Logger` with task name and trace ID, and recorded in `TaskStats` without cancelling future triggers.
  - Graceful shutdown via `stop(Duration timeout)` cancels future triggers and awaits in-flight virtual threads up to `timeout` before interrupting remaining tasks.
  - Deterministic testing via `Clock` injection and `triggerNow(String name)`.
  - Introspection via `isRunning()`, `isClosed()`, `snapshot()`, and `stats(String name)`.
- **`CronExpression`**: Zero-dependency 5-field cron parser (`minute hour day-of-month month day-of-week`) supporting `*`, `*/n`, ranges, lists, month/weekday names (`JAN-DEC`, `SUN-SAT`, `7` as Sunday), standard DOM/DOW semantics, and DST-aware `nextAfter(ZonedDateTime)`.
- **`SchedulerHealthCheck`**: `SchedulerHealthCheck.of(Scheduler)` implementing `io.kestrel.observability.HealthCheck`.

### 3.3 AOT `@Scheduled` (`io.kestrel.aot.scheduling` & `io.kestrel.aot.features.scheduling`)
- **`@Scheduled`**: `@Retention(RetentionPolicy.CLASS)`, `@Target(ElementType.METHOD)` with `every`, `fixedDelay`, `initialDelay`, `cron`, `zone` (default `"UTC"`), `overlap` (`SKIP_IF_RUNNING` / `ALLOW_CONCURRENT`), and `name`.
- **Compile-Time Validation (`ScheduledAotExtension`)**:
  - Declaring class must be concrete, non-private (static if nested), and annotated with `@Singleton` or `@Kestrel`.
  - Method must be non-private, non-static, non-abstract, zero-arg, returning `void`.
  - Exactly one of `every`, `fixedDelay`, or `cron` must be specified.
  - Valid ISO-8601 `Duration` (positive for `every`/`fixedDelay`, non-negative for `initialDelay`, `initialDelay` disallowed with `cron`), valid 5-field `CronExpression`, valid `ZoneId`, `fixedDelay` incompatible with `ALLOW_CONCURRENT`, and unique effective task names.
- **Direct Codegen**: Wires all `@Scheduled` methods into `Scheduler.builder()` using the planned bean instance from `BeanWiringContext` and calls `builder.addComponent(scheduler)` in `<App>_AotApplication`.

---

## 4. Implementation Plan
1. Implement `io.kestrel.concurrency` (`TaskScope`, `Subtask`, `ScopeException`, `ScopeTimeoutException`, `ThrowingFunction`) and comprehensive unit tests in `kestrel-core`.
2. Implement `kestrel-features-scheduling` (`Scheduler`, `TaskConfigurator`, `CronExpression`, `OverlapPolicy`, `TaskStats`, `SchedulerHealthCheck`) and full unit/integration tests.
3. Implement `kestrel-aot-features-scheduling-api` (`@Scheduled`) and `kestrel-aot-features-scheduling` (`ScheduledAotExtension`) with `compile-testing` verification for all happy and error paths.
4. Register all three modules in root `pom.xml`, `kestrel-bom`, `kestrel-aot-processors`, and `kestrel-architecture-tests`.
5. Run Spotless, full `./mvnw clean verify`, and Pitest mutation coverage.
