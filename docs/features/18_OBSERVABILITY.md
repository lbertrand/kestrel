# Feature: Contextual Observability & Java 25 `ScopedValue`

## Vision
Provide production-ready health checks, metrics (Helidon / Prometheus), distributed tracing integration, and virtual-thread-safe request context propagation by wrapping Helidon's native `ObserveFeature` behind Kestrel's Triple-Module facade and Java 25 finalized `ScopedValue`.

## Technical Rationale
Production microservices require `/observe/health`, `/observe/metrics`, and trace correlation out of the box. Legacy `ThreadLocal`-based MDC propagation leaks or scales poorly across millions of virtual threads. Java 25's finalized `ScopedValue` provides immutable, structured, zero-leak context binding per request without exposing any `io.helidon.*` or OpenTelemetry types on `KestrelRequest`.

## Specification

### 1. Observability Triple-Module (`kestrel-*-features-observability`)
*   **Runtime (`kestrel-features-observability`)**:
    *   Library-agnostic `Observability` feature implementing `HelidonServerFeature` wrapping Helidon's `ObserveFeature` (`HealthObserver`, `MetricsObserver`, `TracingObserver`) with `observersDiscoverServices(false)` so disabled observers are never implicitly loaded.
    *   Exposes `/observe/health` (plus `/live`, `/ready`, `/started`) and `/observe/metrics` when enabled.
    *   Programmatic registration: `Kestrel.create().feature(Observability.defaults())` with immutable fluent builders (`endpoint(...)`, `health(...)`, `healthDetails(...)`, `systemHealthChecks(...)`, `metrics(...)`, `tracing(...)`, `healthCheck(...)`, `livenessCheck(...)`, `readinessCheck(...)`, `startupCheck(...)`).
    *   Library-agnostic health types: `HealthCheck`, `HealthResult`, `HealthStatus`, `HealthCheckType`, `NamedHealthCheck`.
*   **Metadata (`kestrel-aot-features-observability-api`)**:
    *   `@Observe` on `@Kestrel` applications (`endpoint`, `health`, `healthDetails`, `systemHealthChecks`, `metrics`, `tracing`).
    *   `@HealthCheck(name = "...", type = Type.READINESS)` on `io.kestrel.observability.HealthCheck` implementations.
*   **AOT Extension (`kestrel-aot-features-observability`)**:
    *   Validates `@Observe` and `@HealthCheck` declarations at compile time and emits direct `builder.feature(Observability.defaults()...)` calls into `<App>_AotApplication`.

### 2. Java 25 `ScopedValue` Trace & Log Context
*   `io.kestrel.TraceContext` binds W3C `traceparent` / `X-Trace-Id` (or freshly generated W3C IDs) into `ScopedValue<TraceContext> CURRENT` around every request lifecycle in `HelidonKestrelHandlerAdapter`.
*   Exposes `TraceContext.current()`, `TraceContext.currentTraceId()`, `toTraceparent()`, and `toLogContext()`.
*   Exposes `req.traceId()` and `req.traceContext()` default methods on `KestrelRequest`:
    ```java
    default String traceId() {
        return TraceContext.currentTraceId();
    }
    ```

## Implementation Plan
1.  **`ScopedValue` Context (`kestrel-core`)**: Add `TraceContext`, `HttpHeaderNames.TRACEPARENT` / `X_TRACE_ID`, `KestrelRequest.traceId()` / `traceContext()`, and `HelidonKestrelHandlerAdapter` per-request binding.
2.  **Runtime Feature (`kestrel-features-observability`)**: Wrap Helidon `ObserveFeature` behind `Observability` and library-agnostic `HealthCheck` / `HealthResult` types.
3.  **AOT Support (`kestrel-aot-features-observability-api` & `kestrel-aot-features-observability`)**: Implement `@Observe`, `@HealthCheck`, and `ObservabilityAotExtension` contributing direct builder calls.
4.  **Verification**: Unit, compile-testing, and HTTP integration tests for `/observe/health*`, `/observe/metrics`, and virtual-thread `TraceContext` isolation across all 27 Maven modules.
