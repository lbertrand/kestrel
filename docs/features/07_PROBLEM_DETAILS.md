# Feature: RFC 9457 Problem Details (Standardized HTTP Errors)

## Vision
Provide machine-readable, RFC 9457-compliant HTTP error responses (`application/problem+json`) out of the box in both programmatic and AOT modes without runtime reflection, runtime registry lookups, or leaking third-party serialization types.

## Technical Rationale
Generic `500 Internal Server Error` or ad-hoc error payloads force every service to reinvent error envelopes and status-code conventions. Standardizing on `io.kestrel.ProblemDetail` with a dedicated zero-reflection `MediaCodec<ProblemDetail>` (`ProblemDetail.codec()`) keeps the hot path allocation-lean, requires no external codec dependencies in `kestrel-core`, and preserves Kestrel's facade integrity.

## Specification

### 1. `ProblemDetail` Record & Standard Exceptions (`kestrel-core`)
*   **`io.kestrel.ProblemDetail`**:
    *   Record fields following RFC 9457: `type` (defaults to `"about:blank"`), `title` (non-blank), `status` (`100`–`599`), `detail` (nullable), `instance` (nullable), and `extensions` (immutable top-level RFC 9457 extension members).
    *   Factories (`of(...)`, `badRequest(...)`, `unauthorized(...)`, `forbidden(...)`, `notFound(...)`, `conflict(...)`, `unprocessableEntity(...)`, `internalServerError(...)`) and immutable withers (`withType`, `withInstance`, `withExtension`, `withExtensions`).
*   **Standard Domain Exceptions (`io.kestrel.exception`)**:
    *   `EntityNotFoundException` -> HTTP `404 Not Found`
    *   `KestrelConstraintException` + `ConstraintViolation(field, message, rule)` -> HTTP `400 Bad Request`

### 2. Zero-Reflection Serialization & Ergonomics (`kestrel-core` & `kestrel-aot-core`)
*   **`ProblemDetail.codec()`**: Zero-reflection `MediaCodec<ProblemDetail>` emitting `MimeTypes.APPLICATION_PROBLEM_JSON` (`application/problem+json`) and reading RFC 9457 JSON without runtime reflection or registry lookups.
*   **Response Helpers**: `KestrelResponse.problem(ProblemDetail)` and `Response.problem(ProblemDetail)`.
*   **Opt-In Exception Mapper**: `ProblemDetailMapper.defaults()` (with optional `.withInternalErrorFallback()`).
*   **AOT Support**: `ProblemDetailMediaGenerator` handles `ProblemDetail` in routes and `@ExceptionHandler` methods via direct `res.problem(...)` / `ProblemDetail.codec()` calls without conflicting with `@Json`.

### 3. Testing Ergonomics (`kestrel-testing`)
*   `KestrelClientResponse.expectProblemDetail()` and `expectProblemDetail(int expectedStatus)` return a fluent `ProblemDetailAssertion` (`hasStatus`, `hasType`, `hasTitle`, `hasDetail`, `hasDetailContaining`, `hasInstance`, `hasExtension`, `satisfies`, `get`).

## Implementation Plan
1.  **Core Primitives (`kestrel-core`)**: Implement `ProblemDetail`, `ProblemDetailCodec`, `ProblemDetailJsonParser`, `ProblemDetailMapper`, `EntityNotFoundException`, `ConstraintViolation`, `KestrelConstraintException`, `MimeTypes.APPLICATION_PROBLEM_JSON`, `KestrelResponse.problem(...)`, and `Response.problem(...)`.
2.  **AOT Media (`kestrel-aot-core` & `kestrel-aot-media-json`)**: Add `ProblemDetailMediaGenerator`, status-preserving `res.problem(...)` codegen, and exclude `ProblemDetail` from `AvajeJsonImports`.
3.  **Test Support (`kestrel-testing`)**: Add `expectProblemDetail(...)` and `ProblemDetailAssertion` to `KestrelClientResponse`.
4.  **Verification**: Unit/integration tests across `kestrel-core`, `kestrel-testing`, `kestrel-aot-core`, `kestrel-aot-media-json`, `kestrel-example`, and `kestrel-aot-example` with 90%+ coverage.
