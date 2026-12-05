# Phase 44: Concurrency, Security & Lifecycle Hardening

## 1. Vision

A cross-module audit of Kestrel's core engine (`kestrel-core`) and 18 runtime feature modules (`kestrel-features-*`) confirmed strong baseline hygiene—zero `synchronized` methods and zero `ThreadLocal` leaks—while surfacing concrete concurrency races, memory leaks, DoS vectors, and lifecycle error-handling gaps accumulated across Phases 1–43.

Phase 44 systematically eliminates every High- and Medium-severity correctness, concurrency, security, and resource-lifecycle defect in `kestrel-core` and `kestrel-features-*`, backed by targeted regression tests that reproduce each failure mode before fixing it.

---

## 2. Technical Rationale

1. **Structured Concurrency & Memory Visibility**: `VirtualSubtask` currently writes completion payloads *after* `state.compareAndSet`, and `TaskScope.fork()` checks `terminatedEarly` and starts virtual threads outside its `ReentrantLock`. Fixing release/acquire ordering and locking `fork()`/`close()` transitions guarantees strict structured-concurrency invariants on Java 25.
2. **Stream, Lifecycle & Shutdown Safety**: `SseEmitter`, `CapturingResponseWrapper`, `KestrelRequest.multipart(...)`, `HelidonKestrel`, `DynamicConfigBuilder`, `KestrelHttpClient`, and `KafkaMessageConsumer` contain error-path resource leaks or shutdown races under client disconnects, startup failures, or concurrent `stop()` calls.
3. **Production Resilience & DoS Protection**: Unbounded JSON recursion in `JwtJsonParser` / `ProblemDetailJsonParser`, $O(F^2)$ fragment reassembly in `HelidonWebSocketListener`, `HALF_OPEN` permit leaks in `CircuitBreaker` + `ResilientHttpExecutor`, monotonic fencing-token resets in `JdbcLockManager`, `scheduledFutures` accumulation in `Scheduler`, and PostgreSQL `25P02` aborted-transaction cascades in `OutboxRelay` must be hardened before production workloads.
4. **Correctness Under Concurrent Load**: Fixing `RateLimiter` timestamp CAS rewind, `IdempotencyFilter` stuck `IN_PROGRESS` keys / query-string omission, `WebSocketRooms` `join`/`leave` TOCTOU, `Database` ambient read-only pool exhaustion, `AccessLogFilter` mapped-exception status reporting, and `ValidationContext` `Double.NaN` bypass ensures predictable behavior under load.

---

## 3. Specification

### 3.1 Core Concurrency, Streams & Lifecycle (`kestrel-core`)
* **`VirtualSubtask`**: Assign `result` / `failure` **before** `state.compareAndSet(State.RUNNING, ...)`; in `exception()`, read `state.get()` before reading `failure`.
* **`TaskScope` & `TaskScopeRunner`**:
  * Perform `closed` / `joined` / `terminatedEarly` checks, `subtasks.add(subtask)`, and `inFlight.incrementAndGet()` atomically under `lock` in `fork()`, and mark `closed` / `terminatedEarly` under `lock` before snapshotting in `close()` / `cancelAllSubtasks()`.
  * Guard `executeSubtask` to return immediately if `subtask.state() != Subtask.State.RUNNING`.
  * Retry `thread.join()` in a loop on `InterruptedException` in `TaskScopeRunner.awaitAllThreadsQuietly` (restoring the interrupt flag once at completion) and join subtasks before throwing `ScopeException` on interrupt in `TaskScope.awaitCompletion()`.
* **Streams & Response Wrapping**:
  * `SseEmitter`: close the underlying `OutputStream` inside the `catch (IOException)` handler (or track `streamClosed` independently) so client disconnects never leak streams.
  * `CapturingResponseWrapper`: close `delegate.outputStream()` with `try-with-resources` in pass-through `send(T, MediaWriter<T>)`; store multi-value case-insensitive headers (preserving multiple `Set-Cookie` headers).
  * `KestrelRequest.multipart(...)`: wrap `inputStream()` in `try-with-resources`.
* **Server Lifecycle & Routing**:
  * `HelidonKestrel`: guard `start()` with an atomic lifecycle state (`NEW` -> `RUNNING` -> `STOPPED`), roll back already-started components in reverse order if startup fails, and isolate each `component.stop(...)` in `try/catch` so all components and `AutoCloseable` config close cleanly.
  * `RouterTree.merge()`: recursively merge overlapping `staticChildren` and `dynamicChild` subtrees rather than overwriting with `putAll`.
* **Filters, Config & Bulkheads**:
  * `HelidonKestrelHandlerAdapter` & `AccessLogFilter`: invoke `ExceptionMapper` dispatch inside the filter-chain terminal boundary so outer access-logging filters observe the final mapped HTTP status (`400`/`401`/`403`/`404`/`413`/`429`/`503`) rather than logging `status=500` at `ERROR`.
  * `Config.watch(...)`: wrap each listener notification in `try/catch (RuntimeException)` and log failures.
  * `Bulkhead.acquirePermit()`: distinguish `InterruptedException` (cancellation) from saturation (`BulkheadFullException` / 503) without incrementing `rejectedCount`.
  * `ConditionalGetFilter`: check for a handler-supplied `ETag` header before hashing the response body, and restrict `Cache-Control` emission to `2xx` / `304` responses.

### 3.2 Runtime Features Hardening (`kestrel-features-*`)
* **HTTP Client (`kestrel-features-http-client`)**:
  * Acquire `Bulkhead` outside `CircuitBreaker.beforeCall()` (or release the `HALF_OPEN` permit on `BulkheadFullException` / `Error`) to eliminate permanent `HALF_OPEN` circuit deadlocks.
  * Return a monotonic `long generation` from `CircuitBreaker.beforeCall()` so stale `CLOSED` completions cannot corrupt `HALF_OPEN` state, and gate admission on `halfOpenInFlight + halfOpenSuccesses >= halfOpenMaxCalls`.
  * Honor `stop(Duration timeout)` via `jdkClient.shutdown()`, `awaitTermination(timeout)`, and `shutdownNow()`, closing `executor` in `finally`.
  * Percent-encode path segments (`%20` instead of `+`), deduplicate `Content-Type` case-insensitively, and cache `RetryPolicy.NONE`.
* **Distributed Locks (`kestrel-features-locks`)**:
  * Soft-release in `JdbcLockManager.release()` (`UPDATE ... SET expires_at_millis = 0 WHERE lock_name = ? AND owner_id = ? AND fencing_token = ?`) to preserve monotonic `fencing_token` increments; restrict contention catches to SQLState `23xxx`/`40xxx` and add an index on `expires_at_millis`.
  * Periodically prune expired leases in `InMemoryLockManager`.
  * Coordinate `LockManagerSupport` renewer interruption/join, log/retry transient renew errors, suppress `release()` exceptions when user work throws, and use monotonic `System.nanoTime()` for wait timeouts.
* **Scheduling (`kestrel-features-scheduling`)**:
  * Replace the unbounded `scheduledFutures` set with a single `AtomicReference<ScheduledFuture<?>>` per `ScheduledTaskState`.
  * Fix `Scheduler.stop()` vs `dispatchVirtualThread()` shutdown races (`RejectedExecutionException` and missed drain), prevent cron early-wakeup double firing by advancing from the prior target timestamp, and enforce `OverlapPolicy.SKIP_IF_RUNNING` on `FIXED_DELAY` vs `triggerNow()`.
* **WebSockets (`kestrel-features-websocket`)**:
  * Track UTF-8 byte lengths incrementally in `HelidonWebSocketListener.appendTextFragment` (eliminating $O(F^2)$ `buf.toString().getBytes(UTF_8)` allocations), check `buffer.available() > maxFrameBytes` before `readBytes()`, and manage `idleWatcher` via `AtomicReference` with cleanup across `onOpen`/`onClose`/`onError`.
  * Use atomic `compute` / `computeIfPresent` in `WebSocketRooms` (`join`/`leave`/`leaveAll`), re-checking `session.isOpen()` and pruning closed sessions on broadcast failure.
* **Security (`kestrel-features-security`)**:
  * Enforce max JSON nesting depth (e.g., `32`) and max JWT token length in `JwtJsonParser` before signature verification.
  * Track `ownsHttpClient` in `JwksKeySource` so `close()` never closes a caller-supplied shared `KestrelHttpClient`.
  * Replace blocking `ReentrantLock` I/O in `JwksKeySource` with singleflight refresh + short failure cooldown, map `HttpClientException` to `UnauthorizedException`, and ignore JWKs whose `"use"` is present and not `"sig"`.
* **Outbox (`kestrel-features-outbox`)**:
  * Probe `SKIP LOCKED` capability once (or via `SAVEPOINT`) and disable only on syntax/unsupported SQLStates (`42601`, `0A000`) to prevent PostgreSQL `25P02` aborted-transaction cascades.
  * Fence status updates (`markPublished`/`markRetry`/`markDeadLetter`) with `AND next_attempt_at_millis = ?`, check `closed.get()` between batch items, catch `DatabaseException` in `OutboxHealthCheck`, and add retention cleanup for old `PUBLISHED` rows.
* **Rate Limiting (`kestrel-features-rate-limit`)**:
  * Prevent stale-timestamp CAS rewind (`Math.max(current.lastRefillMillis(), nowMillis)`), skip CAS on rejection when `elapsed == 0`, compute staleness eviction threshold from full burst refill time when `burst > permits`, and make `X-Forwarded-For` trust opt-in.
* **Idempotency (`kestrel-features-idempotency`)**:
  * Fingerprint `request.uri()` (including query string) instead of `request.path()`.
  * Abandon keys on `store.complete()` failure and on non-cacheable transient statuses (`429`, `5xx`), suppressing `abandon()` exceptions onto the original failure.
  * Add ownership verification (`IN_PROGRESS` + matching claim/hash) to `complete()` and `abandon()`; validate expiry on `JdbcIdempotencyStore` fallback `SELECT`, filter SQLStates (`23xxx`), and support bulk expired-row cleanup; eliminate the global `ReentrantLock` in `InMemoryIdempotencyStore` via `ConcurrentHashMap.compute` and skip `IN_PROGRESS` entries during eviction.
* **Dynamic Config (`kestrel-features-config`)**:
  * Share a single watcher or multi-threaded/virtual-thread executor across multiple `watchFiles()` sources to prevent single-thread starvation; clean up hooks on `build()` failure and execute shutdown hooks in reverse order; isolate listener exceptions, serialize `reload()`/`applyUpdatedConfig`, and close the `onChange()`/`close()` race.
* **JDBC, Validation & Messaging**:
  * `Database`: reuse active ambient transaction in `inTransactionReadOnly()` when `readerDataSource == null`, propagate `rollbackOnly` on nested `inTransaction()` failures, wrap nested `inTransactionReadOnly()` in a read-only view, restore `JdbcTransaction` flags independently inside `try/finally`, and lock `DatabaseMigrations.migrate()` across replicas.
  * `ValidationContext`: reject `Double.NaN` in `min`, `max`, `positive`, and `positiveOrZero`.
  * `InMemoryMessageBus` & `KafkaMessageConsumer`: bound/make message history opt-in, enforce `concurrency` and shutdown drain on `InMemoryMessageBus`, assign unique `client.id` suffixes per Kafka consumer worker, retry `commitSync()` once on shutdown `WakeupException`, and implement `AutoCloseable`.

---

## 4. Implementation Plan

1. Harden `kestrel-core` concurrency (`VirtualSubtask`, `TaskScope`, `TaskScopeRunner`, `Bulkhead`), stream/lifecycle cleanup (`SseEmitter`, `CapturingResponseWrapper`, `KestrelRequest`, `HelidonKestrel`, `Config`), routing (`RouterTree`), and filter dispatch (`HelidonKestrelHandlerAdapter`, `AccessLogFilter`, `ConditionalGetFilter`) with regression tests.
2. Harden `kestrel-features-http-client`, `kestrel-features-locks`, `kestrel-features-scheduling`, and `kestrel-features-websocket` with regression tests reproducing each deadlock, token-reset, leak, and TOCTOU race.
3. Harden `kestrel-features-security`, `kestrel-features-outbox`, `kestrel-features-rate-limit`, `kestrel-features-idempotency`, `kestrel-features-config`, `kestrel-features-jdbc`, `kestrel-features-validation`, and `kestrel-features-messaging` with targeted unit/integration tests.
4. Run Spotless, Checkstyle, Error Prone/NullAway, and full 71-module `./mvnw -o clean verify`.
