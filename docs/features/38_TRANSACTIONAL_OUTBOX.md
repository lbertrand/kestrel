# Phase 38: Transactional Outbox (Triple-Module)

## 1. Vision

Microservices that update a database and publish events to Kafka, RabbitMQ, or webhooks cannot do both atomically without distributed 2PC transactions. If the DB commits and the broker call fails, events are lost; if the broker publishes and the DB rolls back, ghost events escape.

The **Transactional Outbox** pattern solves this cleanly: persist the domain write and the outbox event in the **same short `Database.inTransaction(...)`**, and let a background virtual-thread relay publish pending events reliably with backoff and dead-letter tracking. Phase 38 packages this as a **symmetrical Triple-Module (`kestrel-features-outbox`, `kestrel-aot-features-outbox-api`, `kestrel-aot-features-outbox`)** with zero runtime reflection.

---

## 2. Technical Rationale

* **Built Directly on Kestrel Primitives**: Composes `Database` (`kestrel-features-jdbc`, including `ScopedValue` ambient transactions from Phase 33) and `Scheduler` (`kestrel-features-scheduling`, Phase 29) — no external job-queue framework required.
* **Multi-Instance Safe (`FOR UPDATE SKIP LOCKED`)**: `OutboxRelay` claims batches inside short transactions, supports PostgreSQL `FOR UPDATE SKIP LOCKED` (with portable fallback for H2), and computes exponential backoff for failed deliveries up to `maxAttempts` before moving events to `DEAD_LETTER`.
* **Zero-Reflection AOT Dispatch**: `@OutboxHandler(eventType = "order.created")` methods on `@Singleton` beans are collected at **compile time** and compiled into a direct Java 25 `switch (event.eventType())` dispatcher inside the generated `OutboxRelay` bean — zero classpath scanning, zero reflection, and compile-time duplicate `eventType` detection.

---

## 3. Specification

### 3.1 Runtime (`kestrel-features-outbox` — `io.kestrel.outbox`)
* **`OutboxEvent` (immutable record)**: `long id`, `String eventType`, `String aggregateType`, `String aggregateId`, `String payload`, `Status status` (`PENDING`, `PUBLISHED`, `DEAD_LETTER`), `int attempts`, `Instant nextAttemptAt`, `@Nullable String lastError`, `Instant createdAt`.
* **`Outbox` (`final`, `@Singleton`-friendly)**:
  * `long append(String eventType, String aggregateType, String aggregateId, String payload)` (automatically joins active `Database.inTransaction(...)` `ScopedValue` transaction if bound, or runs on `Database`).
  * `<T> long appendJson(String eventType, String aggregateType, String aggregateId, T payload, MediaWriter<T> writer)`.
* **`OutboxDispatcher` (`@FunctionalInterface`)**: `void dispatch(OutboxEvent event) throws Exception`.
* **`OutboxRelay` (`implements LifecycleComponent, AutoCloseable`)**:
  * Polls pending events via internal `Scheduler`, dispatches each batch, marks `PUBLISHED` on success, applies exponential backoff on failure, and transitions to `DEAD_LETTER` after `maxAttempts`.
  * `OutboxStats stats()` (`pendingCount`, `publishedCount`, `deadLetterCount`) + optional `OutboxHealthCheck` (`kestrel-features-observability` `<optional>true</optional>`).

### 3.2 AOT API & Processor (`kestrel-aot-features-outbox-api` & `kestrel-aot-features-outbox`)
* **`@OutboxRelay` (`io.kestrel.aot.outbox.OutboxRelay`)**: Class-level config on `@Kestrel` / `@Factory` (`pollInterval = "PT1S"`, `batchSize = 50`, `maxAttempts = 10`, `tableName = "kestrel_outbox"`).
* **`@OutboxHandler` (`io.kestrel.aot.outbox.OutboxHandler`)**:
  * `@Target(ElementType.METHOD)`, `@Retention(RetentionPolicy.CLASS)`.
  * Attribute: `String eventType()`.
  * Method parameter: `OutboxEvent` (or typed `@Json` payload record deserialized at compile time with direct `JsonCodec<T>`!).
* **Compile-Time Validation (`OutboxAotExtension`)**:
  * Rejects duplicate `eventType` handlers, non-`@Singleton` owners, `private`/`static`/invalid signatures, and emits a direct Java 25 pattern/string `switch` `OutboxDispatcher` + `Outbox` + `OutboxRelay` into `<App>_AotApplication`.

---

## 4. Implementation Plan

1. Create `kestrel-features-outbox` (`Outbox`, `OutboxEvent`, `OutboxDispatcher`, `OutboxRelay`, `OutboxStats`, optional `OutboxHealthCheck`) backed by `Database` + `Scheduler` with H2 integration tests (`>= 85%` Pitest).
2. Create `kestrel-aot-features-outbox-api` (`@OutboxRelay`, `@OutboxHandler`) and `kestrel-aot-features-outbox` (`OutboxAotExtension`) with `compile-testing` verification.
3. Wire all 3 modules into `pom.xml`, `kestrel-bom`, `kestrel-aot-processors`, and `kestrel-architecture-tests`.
4. Verify with Spotless, full reactor `./mvnw clean verify`, and Pitest.
