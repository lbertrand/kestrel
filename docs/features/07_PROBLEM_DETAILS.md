# Feature: RFC 9457 Problem Details (Standardized HTTP Errors)

## Vision
Provide machine-readable, RFC 9457-compliant HTTP error responses (`application/problem+json`) out of the box in both programmatic and AOT modes without runtime reflection, runtime registry lookups, or leaking third-party serialization types.

## Technical Rationale
Generic `500 Internal Server Error` or ad-hoc error payloads force every service to reinvent error envelopes and status-code conventions. Standardizing on `io.kestrel.ProblemDetail` with explicit `MediaWriter<ProblemDetail>` serialization keeps the hot path allocation-lean and 100% compatible with Kestrel's zero-reflection `MediaCodec<T>` contract.

## Specification

### 1. `ProblemDetail` Record & Standard Exceptions
*   **`io.kestrel.ProblemDetail`** (`@Json`):
    *   Fields following RFC 9457: `String type` (default `"about:blank"`), `String title`, `int status`, `String detail`, `String instance` (nullable/optional), and optional extension properties.
    *   Convenience factories: `ProblemDetail.of(int status, String title, String detail)`, `ProblemDetail.badRequest(String detail)`, `ProblemDetail.notFound(String detail)`, `ProblemDetail.internalError(String detail)`.
*   **Standard Domain Exceptions**:
    *   `io.kestrel.exception.EntityNotFoundException` -> HTTP `404 Not Found`
    *   `io.kestrel.exception.KestrelConstraintException` -> HTTP `400 Bad Request` (structured field/constraint violation list when produced by validation)

### 2. Zero-Reflection Serialization & Mapping
*   **Strict AOT Rule**: Serialization of `ProblemDetail` must use Kestrel's direct `MediaWriter<ProblemDetail>` / `MediaCodec<ProblemDetail>` facade (`res.status(400).send(detail, PROBLEM_DETAIL_CODEC)`) emitting `Content-Type: application/problem+json`—zero runtime registry lookup and zero third-party codec types leaked.
*   Provide built-in opt-in `ExceptionMapper` helpers in `kestrel-core` / `kestrel-media-json` so programmatic and AOT apps can map standard Kestrel exceptions (and uncaught exceptions if desired) to RFC 9457 responses.

### 3. Testing Ergonomics (`kestrel-testing`)
*   Add `KestrelClientResponse` assertion helpers for `application/problem+json` responses (checking `Content-Type`, `status`, `title`, and `detail` cleanly).

## Implementation Plan
1.  **`ProblemDetail` & Exceptions (`kestrel-core`)**: Implement `io.kestrel.ProblemDetail`, `EntityNotFoundException`, `KestrelConstraintException`, and `MimeTypes.APPLICATION_PROBLEM_JSON`.
2.  **JSON Codec & Mapper (`kestrel-media-json`)**: Provide a zero-reflection `ProblemDetail` codec (`MediaCodec<ProblemDetail>`) with `application/problem+json` content type and optional `ExceptionMapper` integration.
3.  **Test Support (`kestrel-testing`)**: Add `expectProblemDetail(...)` helpers to `KestrelClientResponse`.
4.  **Verification**: Unit tests in `kestrel-core` / `kestrel-media-json` / `kestrel-testing` and integration coverage in `kestrel-example` and `kestrel-aot-example` with 90%+ coverage.
