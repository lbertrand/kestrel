# Feature: Resilience, Observability & Type-Safe Validation

## Vision
Integrate built-in validation, standardized error handling (RFC 9457), and virtual-thread-aware observability by bridging Helidon’s native AOT features to Kestrel facades. This ensures Kestrel applications are "production-ready" by default.

## Technical Rationale
Production services require standardized error formats and deep operational insights. Traditional reflection-based validation (like Hibernate Validator) is slow and heavy. By generating AOT validation stubs, we maintain performance while providing a standard API.

## Specification

### 1. Unified AOT Validation
Leverage Jakarta Bean Validation (JSR 380) API as the facade, backed by generated AOT validation stubs.
```java
// Generated RouteProvider logic
var body = req.body(Product.class);
Validator.validate(body); // Direct call to generated code that checks @NotNull, @Min, etc.
return controller.create(body);
```

### 2. Standardized Error Handling (RFC 9457)
Move away from generic 500 errors toward machine-readable "Problem Details."
*   **Status Codes**:
    *   `KestrelConstraintException` -> 400 Bad Request
    *   `EntityNotFoundException` -> 404 Not Found
> **Strict AOT Rule**: Serialization of `ProblemDetail` must use Kestrel's direct `MediaWriter<ProblemDetail>` facade (`res.status(400).send(detail, PROBLEM_DETAIL_CODEC)`)—zero runtime registry lookup and zero third-party codec types leaked.

### 3. Contextual Observability
Bridge directly to Helidon’s `ObserveFeature` which bundles health, metrics (Micrometer), and tracing (OpenTelemetry). Request and trace context propagation must use **Java 25 finalized Scoped Values** (`java.lang.ScopedValue`) rather than legacy `ThreadLocal` variables to stay lightweight and leak-free across millions of virtual threads.
```java
// traceId() and logContext() exposed via KestrelRequest facade (backed by ScopedValue)
public String traceId() {
    return TRACE_CONTEXT.isBound() ? TRACE_CONTEXT.get().traceId() : "none";
}
```

## Implementation Plan
1.  **Validation Extension**: Implement a `KestrelAotExtension` to detect `@Valid` and generate direct boolean-branch validation logic.
2.  **ProblemDetail Record**: Implement `io.kestrel.ProblemDetail` following RFC 9457 (Type, Title, Status, Detail).
3.  **Observability Wrapper**: Create `kestrel-features-observability` that wraps Helidon's native providers.
4.  **Integration**: Update `HelidonKestrel` to automatically register `/observe/health` and `/observe/metrics` if the module is present.
5.  **Test Support**: Update `KestrelClient` to assert against `application/problem+json` response bodies.
