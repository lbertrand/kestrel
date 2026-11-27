# Phase 32: Cloud-Native Structured JSON Logging & Access Logs

## 1. Vision

Containerized cloud-native services ingest logs into Datadog, Grafana Loki, CloudWatch, or ELK pipelines that expect single-line JSON log records correlated by trace ID, plus structured HTTP access logs (`method`, `path`, `status`, `durationMs`, `traceId`). Today Kestrel uses JDK `System.Logger` (routed through `helidon-logging-jul`) with default plain-text JUL formatting and no automatic `traceId` or access-log filter.

Phase 32 provides a **zero-reflection, `ThreadLocal`-free structured JSON log formatter** and an **opt-in HTTP `AccessLogFilter`**, both automatically enriched with `traceId` from Java 25 `ScopedValue<TraceContext>`.

---

## 2. Technical Rationale

* **Zero `ThreadLocal` / MDC Leakage**: Traditional SLF4J MDC uses `ThreadLocal`, which breaks or leaks across virtual threads. Kestrel already binds `TraceContext.CURRENT` via Java 25 `ScopedValue` on every HTTP request and every `@Scheduled` / `TaskScope` virtual thread. Reading `TraceContext.currentTraceId()` directly inside `JsonLogFormatter` and `AccessLogFilter` gives automatic correlation with zero `ThreadLocal`.
* **Zero-Reflection JSON Encoding**: `JsonLogFormatter` writes escaped JSON directly to a `StringBuilder` without reflection, object mappers, or per-record `Map` allocations, keeping GC pressure minimal under high request rates.
* **Facade & Library-Agnostic Design**: Built purely on `java.util.logging.Formatter`, `System.Logger`, `KestrelFilter`, and `io.kestrel.TraceContext` in `kestrel-core` (no Logback/Log4j/SLF4J runtime dependency forced on users).

---

## 3. Specification

### 3.1 Structured Log Output (`JsonLogFormatter`)
Every log record emits one newline-terminated JSON object:
```json
{"ts":"2026-11-27T10:30:00.123456Z","level":"INFO","logger":"io.kestrel.helidon.HelidonKestrel","thread":"kestrel-sched-heartbeat-1","traceId":"4bf92f3577b34da6a3ce929d0e0e4736","msg":"Kestrel server starting on host 0.0.0.0 and port 8080"}
```
* Fields: `ts` (ISO-8601 UTC), `level`, `logger`, `thread` (virtual-thread name or `"virtual-" + threadId()`), `traceId` (omitted when `"none"` unless `includeEmptyTraceId` is enabled), `msg` (`MessageFormat`-resolved & JSON-escaped), and optional `error` / `stack` when `record.getThrown() != null`.

### 3.2 Structured HTTP Access Logging (`AccessLogFilter`)
* **`AccessLogFilter implements KestrelFilter` (`io.kestrel.logging.AccessLogFilter`)**:
  * Logs every completed HTTP request via `System.Logger` (`io.kestrel.access`) with `method`, `path`, `status`, `durationMs`, `traceId`, and optional `excludePrefixes` (default excluding `/observe/health*` so Kubernetes probes do not flood logs) plus sensitive header redaction (`Authorization`, `Cookie`, `Set-Cookie` never logged).
  * `AccessLogFilter.defaults()` / `AccessLogFilter.builder().excludePrefix("/observe/health").build()`.
  * Registered programmatically via `Kestrel.create().filter(AccessLogFilter.defaults())` or `kestrel.logging.access-log=true`.

### 3.3 Programmatic, Config & AOT Wiring
* **Programmatic (`io.kestrel.logging.KestrelLogging` in `kestrel-core`)**:
  * `KestrelLogging.enableJson()` / `KestrelLogging.configure(Config)` installs `JsonLogFormatter` on root JUL `Handler`s cleanly and idempotently.
  * `KestrelLogging.restoreDefault()` restores standard formatting (for tests).
* **Configuration Keys**:
  * `kestrel.logging.format=json|text` (default `text`)
  * `kestrel.logging.access-log=true|false` (default `false`)
* **AOT (`@Observe`)**:
  * `boolean jsonLogging() default false` and `boolean accessLog() default false` attributes on `@Observe` (`kestrel-aot-features-observability-api`).
  * `ObservabilityAotExtension` emits `KestrelLogging.enableJson();` and `builder.filter(AccessLogFilter.defaults());` directly into `<App>_AotApplication` when enabled.

---

## 4. Implementation Plan

1. Implement `JsonLogFormatter`, `KestrelLogging`, and `AccessLogFilter` in `kestrel-core` (`io.kestrel.logging`), hook `kestrel.logging.format=json` and `kestrel.logging.access-log=true` in `HelidonKestrel`, and add comprehensive unit/integration tests.
2. Add `jsonLogging` and `accessLog` to `@Observe` (`kestrel-aot-features-observability-api`) and direct codegen in `ObservabilityAotExtension` (`kestrel-aot-features-observability`) with `compile-testing` verification.
3. Add `"io.kestrel.logging"` / `"io.kestrel.logging.."` to ArchUnit guardrails (`NullSafetyAndHygieneArchTest`, `ThreadSafetyAndVirtualThreadArchTest`, `FacadeIntegrityArchTest`).
4. Verify with Spotless, full reactor `./mvnw clean verify`, and Pitest on `kestrel-core`.
