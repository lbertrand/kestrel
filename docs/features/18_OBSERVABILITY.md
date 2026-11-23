# Feature: Contextual Observability & Java 25 `ScopedValue`

## Vision
Provide production-ready health checks, metrics (Micrometer), distributed tracing (OpenTelemetry), and virtual-thread-safe request context propagation by wrapping Helidon's native `ObserveFeature` behind Kestrel's Triple-Module facade and Java 25 finalized `ScopedValue`.

## Technical Rationale
Production microservices require `/observe/health`, `/observe/metrics`, and trace correlation out of the box. Legacy `ThreadLocal`-based MDC propagation leaks or scales poorly across millions of virtual threads. Java 25's finalized `ScopedValue` provides immutable, structured, zero-leak context binding per request without exposing any `io.helidon.*` or OpenTelemetry types on `KestrelRequest`.

## Specification

### 1. Observability Triple-Module (`kestrel-*-features-observability`)
*   **Runtime (`kestrel-features-observability`)**:
    *   Library-agnostic `Observability` feature implementing `HelidonServerFeature` wrapping Helidon's `ObserveFeature` (health, metrics, tracing) without leaking Helidon types.
    *   Automatically exposes `/observe/health` and `/observe/metrics` when enabled.
    *   Programmatic registration: `Kestrel.create().feature(Observability.defaults())` (plus fluent health-check registration and metrics/tracing toggles).
*   **Metadata (`kestrel-aot-features-observability-api`)**:
    *   `@Observe` / `@HealthCheck` annotations for `@Kestrel` applications.
*   **AOT Extension (`kestrel-aot-features-observability`)**:
    *   Validates observability annotations at compile time and emits direct `builder.feature(Observability...)` calls into `<App>_AotApplication`.

### 2. Java 25 `ScopedValue` Trace & Log Context
*   Bind request trace metadata inside a finalized Java 25 `ScopedValue<TraceContext>` around each request lifecycle.
*   Expose `traceId()` (and structured log context accessors) on `KestrelRequest` / Kestrel's context facade:
    ```java
    public String traceId() {
        return TRACE_CONTEXT.isBound() ? TRACE_CONTEXT.get().traceId() : "none";
    }
    ```

## Implementation Plan
1.  **Runtime Feature (`kestrel-features-observability`)**: Wrap Helidon `ObserveFeature` (health + metrics + tracing) behind `Observability implements HelidonServerFeature`.
2.  **`ScopedValue` Context**: Add Java 25 `ScopedValue` trace/request context propagation and `KestrelRequest.traceId()` support.
3.  **AOT Support (`kestrel-aot-features-observability-api` & `kestrel-aot-features-observability`)**: Implement `@Observe` annotation and `ObservabilityAotExtension` contributing direct builder calls.
4.  **Verification**: Integration tests for `/observe/health`, `/observe/metrics`, trace ID propagation across virtual threads, and 90%+ coverage.
