# Phase 31: Outbound HTTP Resilience

## 1. Vision

Real-world microservices call downstream HTTP APIs where transient `502`/`503`/`504`/`429` responses, brief connection resets, or downstream brownouts occur regularly. `KestrelHttpClient` already provides virtual-thread execution, `MediaCodec<T>` serialization, `TraceContext` propagation, and `ProblemDetail` decoding — Phase 31 adds zero-reflection, lock-free resilience (**retries with exponential backoff & jitter**, **circuit breaking**, and **per-request timeouts**) across both Programmatic and AOT `@HttpClient` modes.

---

## 2. Technical Rationale

* **No Reflection / No Legacy Thread Pools**: Resilience4j and similar libraries rely heavily on proxies, reflection, or scheduled executor pools. Kestrel implements `RetryPolicy` and `CircuitBreaker` using plain immutable value objects, `AtomicReference` CAS state machines, and Java 25 virtual-thread `Thread.sleep(...)` backoff (zero carrier-thread pinning, zero `synchronized` methods, zero extra dependencies).
* **Safe-Method-Only Default for Retries**: Blindly retrying `POST` or `PATCH` requests can cause duplicate writes. By default, `RetryPolicy` only retries idempotent HTTP methods (`GET`, `HEAD`, `PUT`, `DELETE`, `OPTIONS`) unless the caller explicitly enables `retryNonIdempotent(true)` or specifies an explicit method set.
* **`Retry-After` Respect**: When a downstream server returns `429 Too Many Requests` or `503 Service Unavailable` with a numeric `Retry-After` header (capped by `maxBackoff`), `RetryPolicy` honors it before sleeping on the virtual thread.
* **Lock-Free Circuit Breaker**: A `CircuitBreaker` transitions cleanly across `CLOSED -> OPEN -> HALF_OPEN` using `AtomicReference<State>` and `Clock` injection (for deterministic unit testing without `Thread.sleep`), failing fast with `CircuitOpenException` (`HttpClientException` subclass) when open.

---

## 3. Specification

### 3.1 Programmatic API (`kestrel-features-http-client` — `io.kestrel.httpclient`)
* **`RetryPolicy` (immutable `final` class)**:
  * `RetryPolicy.builder()` with:
    * `maxAttempts(int)` (default `3`, minimum `1`)
    * `initialBackoff(Duration)` (default `100ms`)
    * `maxBackoff(Duration)` (default `2s`)
    * `multiplier(double)` (default `2.0`)
    * `jitterFactor(double)` (`[0.0, 1.0]`, default `0.2`)
    * `retryOnStatuses(Set<Integer>)` (default `{429, 502, 503, 504}`)
    * `retryOnNetworkErrors(boolean)` (default `true` for `IOException` / connect / timeout)
    * `retryNonIdempotent(boolean)` (default `false`)
  * `RetryPolicy.none()` (disables retries, `maxAttempts = 1`).
* **`CircuitBreaker` (thread-safe `final` class)**:
  * `enum State { CLOSED, OPEN, HALF_OPEN }`
  * `CircuitBreaker.builder(String name)` with `failureThreshold(int)` (default `5`), `openDuration(Duration)` (default `30s`), `halfOpenMaxCalls(int)` (default `1`), `clock(Clock)` (default `Clock.systemUTC()`).
  * `state()`, `metrics()` (failure count, consecutive failures, rejected count), and `reset()`.
* **`CircuitOpenException extends HttpClientException`**:
  * Thrown immediately when an outbound request is rejected by an `OPEN` circuit breaker (carrying `breakerName` and `remainingOpenDuration`).
* **`HttpClientConfig` & `HttpClientRequest` Integration**:
  * `HttpClientConfig.Builder.retryPolicy(RetryPolicy)` and `.circuitBreaker(CircuitBreaker)`.
  * `HttpClientConfig.fromConfig(Config, String prefix)` keys: `retry.max-attempts`, `retry.initial-backoff`, `retry.max-backoff`, `retry.jitter`, `circuit-breaker.failure-threshold`, `circuit-breaker.open-duration`.
  * `HttpClientRequest.Builder.timeout(Duration)` (already supported) + `.retryPolicy(RetryPolicy)` per-request override.

### 3.2 AOT API & Processor (`kestrel-aot-features-http-client-api` & `kestrel-aot-features-http-client`)
* **`@Retry` (`io.kestrel.aot.httpclient.Retry`)**:
  * `@Target({ElementType.TYPE, ElementType.METHOD})`, `@Retention(RetentionPolicy.CLASS)`.
  * Attributes: `int maxAttempts() default 3`, `String initialBackoff() default "PT0.1S"`, `String maxBackoff() default "PT2S"`, `double jitter() default 0.2`, `int[] statuses() default {429, 502, 503, 504}`, `boolean retryNonIdempotent() default false`.
* **`@CircuitBreaker` (`io.kestrel.aot.httpclient.CircuitBreaker`)**:
  * `@Target(ElementType.TYPE)`, `@Retention(RetentionPolicy.CLASS)`.
  * Attributes: `int failureThreshold() default 5`, `String openDuration() default "PT30S"`, `int halfOpenMaxCalls() default 1`, `String name() default ""`.
* **`@Timeout` (`io.kestrel.aot.httpclient.Timeout`)**:
  * `@Target({ElementType.TYPE, ElementType.METHOD})`, `@Retention(RetentionPolicy.CLASS)`.
  * Attribute: `String value()` (ISO-8601 duration, e.g. `"PT2S"`).
* **Compile-Time Validation**:
  * Validates `maxAttempts >= 1`, positive ISO-8601 durations, `jitter` in `[0.0, 1.0]`, `failureThreshold >= 1`, `halfOpenMaxCalls >= 1`, valid HTTP status codes `[100..599]`.
  * Emits direct `RetryPolicy.builder()...` and `CircuitBreaker.builder(...)` calls inside `<Interface>_HttpClientImpl` with zero reflection.

---

## 4. Implementation Plan

1. Implement `RetryPolicy`, `CircuitBreaker`, `CircuitOpenException`, and `HttpClientConfig` / `KestrelHttpClient` execution pipeline in `kestrel-features-http-client` with deterministic `Clock`-backed and mock-server unit/integration tests and `>= 85%` Pitest coverage.
2. Add `@Retry`, `@CircuitBreaker`, and `@Timeout` to `kestrel-aot-features-http-client-api`, and update `HttpClientAotExtension` / `HttpClientClassGenerator` in `kestrel-aot-features-http-client` with compile-testing coverage.
3. Verify with Spotless, full reactor `./mvnw clean verify`, and Pitest on `kestrel-features-http-client`.
