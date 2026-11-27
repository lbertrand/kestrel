# Phase 36: Rate Limiting (Triple-Module)

## 1. Vision

Public APIs, authentication endpoints, and multi-tenant services need per-client or per-route rate limiting to prevent abuse and noisy-neighbor exhaustion. Implementing rate limiting ad hoc leads to `synchronized` bottlenecks, unbounded `ConcurrentHashMap` memory leaks over unique IPs, or inconsistent `429` error responses.

Phase 36 provides a **symmetrical Triple-Module (`kestrel-features-rate-limit`, `kestrel-aot-features-rate-limit-api`, `kestrel-aot-features-rate-limit`)** with a lock-free token-bucket `RateLimiter`, standard HTTP `429` RFC 9457 `ProblemDetail` + `Retry-After` / `X-RateLimit-*` headers, and compile-time `@RateLimit` AOT route guards.

---

## 2. Technical Rationale

* **Lock-Free Token Bucket & Bounded Key Store**: Each bucket updates tokens via CAS (`AtomicReference` / `AtomicLong` nano-timestamps + `Clock` injection), avoiding `synchronized` methods and virtual-thread pinning. Bucket maps are size-bounded with automatic stale-entry eviction so rotating attacker IPs cannot exhaust heap memory.
* **Decoupled AOT Integration via `RouteGuardGenerator`**: Following Kestrel's colocated AOT architecture (just like `SecurityRouteGuardGenerator` in Phase 24), `@RateLimit` on `@Path` controllers or methods emits direct `RateLimiter.tryAcquire(...)` checks inside `*_RouteProvider` with zero runtime proxies or reflection.
* **Flexible Key Extraction**: Built-in `RateLimitKey` strategies (`IP`, `PRINCIPAL` via `SecurityContext`/`KestrelRequest`, `HEADER`, or custom `Function<KestrelRequest, String>`) cover unauthenticated login routes as well as authenticated multi-tenant APIs.

---

## 3. Specification

### 3.1 Runtime (`kestrel-features-rate-limit` — `io.kestrel.ratelimit`)
* **`RateLimitKey` enum**: `IP`, `PRINCIPAL`, `HEADER`, `GLOBAL`.
* **`RateLimiter` (`final`, thread-safe)**:
  * `RateLimiter.builder()` with `permits(int)` (requests per window), `period(Duration)`, `burst(int)` (defaults to `permits`), `maxTrackedKeys(int)` (default `10_000`), `keyExtractor(...)`, `clock(Clock)`.
  * `RateLimitDecision tryAcquire(String key)` returning `allowed`, `remaining`, `limit`, `retryAfter`.
  * `KestrelFilter asFilter()` (and `RateLimiter.filter(...)`) setting `X-RateLimit-Limit`, `X-RateLimit-Remaining`, and on rejection `Retry-After` + HTTP `429 Too Many Requests` RFC 9457 `ProblemDetail` (`RateLimitExceededException`).

### 3.2 AOT API & Processor (`kestrel-aot-features-rate-limit-api` & `kestrel-aot-features-rate-limit`)
* **`@RateLimit` (`io.kestrel.aot.ratelimit.RateLimit`)**:
  * `@Target({ElementType.TYPE, ElementType.METHOD})`, `@Retention(RetentionPolicy.CLASS)`.
  * Attributes: `int requests()`, `String per()`, `Key key() default Key.IP`, `String header() default ""`, `int burst() default 0` (0 = same as `requests`).
* **Compile-Time Validation (`RateLimitAotExtension` / `RateLimitRouteGuardGenerator`)**:
  * Rejects `requests <= 0`, invalid/non-positive ISO-8601 `per` duration, `burst < 0`, `Key.HEADER` with blank `header`, and placement on non-route/private/static methods.
  * Emits direct `RateLimiter` fields and per-route `KestrelFilter` / guard invocations in `*_RouteProvider`.

---

## 4. Implementation Plan

1. Create `kestrel-features-rate-limit` (`RateLimiter`, `RateLimitDecision`, `RateLimitKey`, `RateLimitExceededException`) with `Clock`-deterministic unit tests and Helidon filter integration tests (`>= 85%` Pitest).
2. Create `kestrel-aot-features-rate-limit-api` (`@RateLimit`) and `kestrel-aot-features-rate-limit` (`RateLimitRouteGuardGenerator` / `RateLimitAotExtension`) with `compile-testing` verification.
3. Wire all 3 modules into `pom.xml`, `kestrel-bom`, `kestrel-aot-processors`, and `kestrel-architecture-tests`.
4. Verify with Spotless, full reactor `./mvnw clean verify`, and Pitest.
