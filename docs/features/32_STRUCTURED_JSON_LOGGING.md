# Phase 32: Cloud-Native Structured JSON Logging

## 1. Vision

Containerized cloud-native services ingest logs into Datadog, Grafana Loki, CloudWatch, or ELK pipelines that expect single-line JSON log records correlated by trace ID. Today Kestrel uses JDK `System.Logger` (routed through `helidon-logging-jul`) with default plain-text JUL formatting and no automatic `traceId` field.

Phase 32 provides a **zero-reflection, `ThreadLocal`-free structured JSON log formatter** that automatically enriches every log line with `traceId` from Java 25 `ScopedValue<TraceContext>`.

---

## 2. Technical Rationale

* **Zero `ThreadLocal` / MDC Leakage**: Traditional SLF4J MDC uses `ThreadLocal`, which breaks or leaks across virtual threads. Kestrel already binds `TraceContext.CURRENT` via Java 25 `ScopedValue` on every HTTP request and every `@Scheduled` / `TaskScope` virtual thread. Reading `TraceContext.currentTraceId()` directly inside the formatter gives automatic correlation with zero `ThreadLocal`.
* **Zero-Reflection JSON Encoding**: `JsonLogFormatter` writes escaped JSON directly to a `StringBuilder` without reflection, object mappers, or per-record `Map` allocations, keeping GC pressure minimal under high request rates.
* **Facade & Library-Agnostic Design**: Built purely on `java.util.logging.Formatter` and `io.kestrel.TraceContext` in `kestrel-core` (no Logback/Log4j/SLF4J runtime dependency forced on users).

---

## 3. Specification

### 3.1 Output Format (Single-Line NDJSON)
Every log record emits one newline-terminated JSON object:
```json
{"ts":"2026-11-27T10:30:00.123456Z","level":"INFO","logger":"io.kestrel.helidon.HelidonKestrel","thread":"kestrel-sched-heartbeat-1","traceId":"4bf92f3577b34da6a3ce929d0e0e4736","msg":"Kestrel server starting on host 0.0.0.0 and port 8080"}
```
* Fields:
  * `ts`: ISO-8601 UTC instant (`record.getInstant()`).
  * `level`: Log level name (`INFO`, `WARNING`, `SEVERE`, `FINE`, etc.).
  * `logger`: Logger name (nullable fallback to `"root"`).
  * `thread`: `Thread.currentThread().getName()` (virtual-thread name when named, or `"virtual-" + threadId()` when unnamed).
  * `traceId`: `TraceContext.currentTraceId()` (included whenever bound, or omitted / `"none"` consistently — configurable via `includeEmptyTraceId`, default omitted when `"none"` to keep background/boot logs clean).
  * `msg`: Formatted message with `{0}` placeholders resolved via `MessageFormat` when parameters are present, JSON-escaped cleanly (handling quotes, backslashes, control chars, newlines).
  * `error` & `stack`: Included only when `record.getThrown() != null`, capturing exception class, message, and truncated/full stack trace cleanly escaped as JSON.

### 3.2 Programmatic, Config & AOT Wiring
* **Programmatic (`io.kestrel.logging.KestrelLogging` & `JsonLogFormatter` in `kestrel-core`)**:
  * `KestrelLogging.enableJson()` / `KestrelLogging.configure(Config)` installs `JsonLogFormatter` on the root JUL `Handler`s (`Logger.getLogger("")`) cleanly and idempotently.
  * `KestrelLogging.restoreDefault()` restores standard formatting (useful in tests).
* **Configuration Key**:
  * `kestrel.logging.format=json|text` (default `text`), checked automatically by `HelidonKestrel` during server startup when `Config` specifies `json`.
* **AOT (`@Observe`)**:
  * Optional `boolean jsonLogging() default false` attribute on `@Observe` (`kestrel-aot-features-observability-api`) — when `true`, `ObservabilityAotExtension` emits `KestrelLogging.enableJson();` directly into `<App>_AotApplication` before server creation.

---

## 4. Implementation Plan

1. Implement `JsonLogFormatter` and `KestrelLogging` in `kestrel-core` (`io.kestrel.logging`), hook `kestrel.logging.format=json` in `HelidonKestrel`, and add comprehensive unit tests (JSON escaping, `TraceContext` `ScopedValue` enrichment inside `TaskScope`, `MessageFormat` params, exception/stack serialization, idempotent root logger installation).
2. Add `boolean jsonLogging() default false` to `@Observe` (`kestrel-aot-features-observability-api`) and direct `KestrelLogging.enableJson()` codegen in `ObservabilityAotExtension` (`kestrel-aot-features-observability`) with `compile-testing` verification.
3. Add `"io.kestrel.logging"` / `"io.kestrel.logging.."` to ArchUnit guardrails (`NullSafetyAndHygieneArchTest`, `ThreadSafetyAndVirtualThreadArchTest`, `FacadeIntegrityArchTest`).
4. Verify with Spotless, full reactor `./mvnw clean verify`, and Pitest on `kestrel-core`.
