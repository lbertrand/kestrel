# Phase 37: Idempotency Keys (Triple-Module)

## 1. Vision

When clients or upstream gateways retry `POST`, `PUT`, or `PATCH` requests after network timeouts (including services using Phase 31 `RetryPolicy`), duplicate mutations can charge cards twice or create duplicate orders. The standard HTTP solution is the **`Idempotency-Key` header** (Stripe / IETF draft pattern): deduplicating in-flight retries, replaying the original response on completed retries, and rejecting key reuse with a different request payload.

Phase 37 provides a **symmetrical Triple-Module (`kestrel-features-idempotency`, `kestrel-aot-features-idempotency-api`, `kestrel-aot-features-idempotency`)** with zero runtime reflection.

---

## 2. Technical Rationale

* **Zero-Reflection `IdempotencyStore` SPI**: Works out of the box with a bounded, TTL-expiring `InMemoryIdempotencyStore` (single-instance / tests) and ships an optional JDBC-backed store (`kestrel-features-jdbc` `<optional>true</optional>`) for multi-instance production deployments without forcing JDBC on every user.
* **Payload Fingerprinting**: Stores a SHA-256 hash of `(method, path, body)` alongside each key. Reusing the same `Idempotency-Key` with a different body fails fast with `422 Unprocessable Content` / `409 Conflict` RFC 9457 `ProblemDetail`.
* **In-Flight Locking**: Concurrent duplicate requests with the same key while the first is still running receive `409 Conflict` (`"Request with this Idempotency-Key is already in progress"`) rather than executing twice.
* **Compile-Time Route Enforcement**: `@Idempotent` on `@Get` or `@Delete` (which are already idempotent) or non-route methods is caught as a compile-time error in `IdempotencyAotExtension`.

---

## 3. Specification

### 3.1 Runtime (`kestrel-features-idempotency` — `io.kestrel.idempotency`)
* **`IdempotencyRecord` (immutable record)**: `String key`, `String requestHash`, `State state` (`IN_PROGRESS`, `COMPLETED`), `int status`, `Map<String, String> headers`, `byte[] body`, `Instant expiresAt`.
* **`IdempotencyStore` SPI**:
  * `ClaimResult claim(String key, String requestHash, Duration ttl)` (`ACQUIRED`, `IN_PROGRESS`, `REPLAY(record)`, `HASH_MISMATCH`).
  * `void complete(String key, int status, Map<String, String> headers, byte[] body, Duration ttl)`.
  * `void abandon(String key)` (called if handler throws an unhandled exception so the client can safely retry).
  * Implementations: `InMemoryIdempotencyStore` (bounded + TTL + `Clock`) and `JdbcIdempotencyStore` (optional, backed by `Database`).
* **`IdempotencyFilter implements KestrelFilter`**:
  * Configurable `headerName` (default `"Idempotency-Key"`), `ttl` (default `24h`), `required` (default `false` — or `true` to reject missing key with `400`).

### 3.2 AOT API & Processor (`kestrel-aot-features-idempotency-api` & `kestrel-aot-features-idempotency`)
* **`@Idempotent` (`io.kestrel.aot.idempotency.Idempotent`)**:
  * `@Target(ElementType.METHOD)`, `@Retention(RetentionPolicy.CLASS)`.
  * Attributes: `String ttl() default "PT24H"`, `boolean required() default false`, `String header() default "Idempotency-Key"`.
* **Compile-Time Validation (`IdempotencyAotExtension` / `RouteGuardGenerator`)**:
  * Rejects `@Idempotent` on `@Get`/`@Delete` or non-route/private/static methods, invalid/non-positive `ttl`, or blank `header`.
  * Resolves `IdempotencyStore` from `BeanWiringContext` (falling back to `InMemoryIdempotencyStore` if none defined) and wraps the route handler directly in `*_RouteProvider`.

---

## 4. Implementation Plan

1. Create `kestrel-features-idempotency` (`IdempotencyStore`, `InMemoryIdempotencyStore`, optional `JdbcIdempotencyStore`, `IdempotencyFilter`) with full unit and integration tests (`>= 85%` Pitest).
2. Create `kestrel-aot-features-idempotency-api` (`@Idempotent`) and `kestrel-aot-features-idempotency` (`IdempotencyAotExtension`) with `compile-testing` verification.
3. Wire all 3 modules into `pom.xml`, `kestrel-bom`, `kestrel-aot-processors`, and `kestrel-architecture-tests`.
4. Verify with Spotless, full reactor `./mvnw clean verify`, and Pitest.
