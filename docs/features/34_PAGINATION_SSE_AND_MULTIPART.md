# Phase 34: Pagination Primitives, Server-Sent Events (SSE) & Multipart Uploads

## 1. Vision

Most real-world HTTP APIs hit three common data-exchange needs beyond simple JSON request/response bodies:
1. **Pagination (`PageRequest`, `Page<T>`, `CursorPage<T>`)** — with built-in `maxLimit` DoS clamping so `?limit=1000000` never blows up memory.
2. **Server-Sent Events (`text/event-stream`)** — streaming live updates, job progress, or LLM tokens cleanly on Java 25 virtual threads without reactive `Flux` operators.
3. **Multipart File Uploads (`multipart/form-data`)** — bounded, size-checked upload handling (`maxBytes`, `maxParts`) without leaking Helidon parser types.

Phase 34 adds these three primitives directly to `kestrel-core` + `kestrel-aot-core(-api)` with zero runtime reflection and strict facade integrity.

---

## 2. Technical Rationale

* **Core HTTP Facade Completeness**: Pagination records, `SseEmitter`, and `MultipartForm` are core HTTP/API transport primitives (analogous to `Response<T>` and `ProblemDetail`), so keeping them in `kestrel-core` and `kestrel-aot-core(-api)` avoids forcing extra dependencies on standard web handlers.
* **Virtual-Thread-Native SSE**: Each SSE connection already runs on its own virtual thread; writing `SseEvent` frames sequentially with flush + disconnect detection (`isClosed()`) needs zero callbacks or reactive backpressure machinery.
* **Compile-Time Safety & OpenAPI Integration**: AOT `@Pagination(defaultLimit, maxLimit)`, `@Sse`, and `@Multipart(maxBytes, maxParts)` / `@Part("...")` generate direct extraction, bounds checking, and OpenAPI schema/media-type metadata at compile time.

---

## 3. Specification

### 3.1 Pagination (`io.kestrel`)
* **`PageRequest` (immutable record)**: `int offset`, `int limit`, `int maxLimit` (validates `offset >= 0`, `limit >= 1`, clamps `limit = Math.min(limit, maxLimit)`, helper `PageRequest.of(int offset, int limit)` and `PageRequest.fromQuery(KestrelRequest req, int defaultLimit, int maxLimit)`).
* **`Page<T>` (immutable record)**: `List<T> items`, `long total`, `int offset`, `int limit`, `boolean hasMore`.
* **`CursorPage<T>` (immutable record)**: `List<T> items`, `@Nullable String nextCursor`, `boolean hasMore`.
* **AOT (`@Pagination`)**: Parameter annotation on route methods (`@Pagination(defaultLimit = 20, maxLimit = 100) PageRequest page`) generating direct `PageRequest.fromQuery(req, 20, 100)` calls in `*_RouteProvider`.

### 3.2 Server-Sent Events (`io.kestrel.http`)
* **`SseEvent` (immutable record)**: `@Nullable String id`, `@Nullable String event`, `String data`, `@Nullable Duration retry` with `SseEvent.data(String)`, `SseEvent.of(String event, String data)`, and builder.
* **`SseEmitter` (`implements AutoCloseable`)**: `void send(SseEvent event)`, `<T> void sendJson(T payload, MediaWriter<T> writer)`, `void comment(String text)`, `boolean isClosed()`, `void close()`.
* **`KestrelResponse.sse(Consumer<SseEmitter> handler)`**: Sets `Content-Type: text/event-stream; charset=utf-8`, `Cache-Control: no-cache`, flushes events as written, and closes cleanly on client disconnect or handler exit.
* **AOT (`@Sse`)**: Method annotation on `@Get` route handlers injecting `SseEmitter` directly without needing `KestrelResponse`.

### 3.3 Multipart Uploads (`io.kestrel.http`)
* **`MultipartPart` (immutable `final` class)**: `String name`, `@Nullable String filename`, `@Nullable String contentType`, `long size`, `byte[] bytes()`, `String asString()`, `InputStream inputStream()`.
* **`MultipartForm` (`implements AutoCloseable`)**: `Optional<MultipartPart> part(String name)`, `List<MultipartPart> parts(String name)`, `List<MultipartPart> parts()`, `Optional<String> field(String name)`.
* **`KestrelRequest.multipart(long maxTotalBytes, int maxParts)`**: Parses `multipart/form-data` with strict size/part limits (throwing `PayloadTooLargeException` -> HTTP `413` `ProblemDetail` when exceeded).
* **AOT (`@Multipart` & `@Part`)**: `@Multipart(maxBytes = 10_485_760, maxParts = 16)` on route methods + `@Part("file") MultipartPart file` or `MultipartForm` parameter injection validated at compile time.

---

## 4. Implementation Plan

1. Implement `PageRequest`, `Page<T>`, `CursorPage<T>`, `SseEvent`, `SseEmitter`, `MultipartPart`, `MultipartForm`, and `HelidonKestrelRequest`/`HelidonKestrelResponse` backing adapters in `kestrel-core`.
2. Add `@Pagination`, `@Sse`, `@Multipart`, and `@Part` to `kestrel-aot-core-api` and compile-time validation + codegen in `kestrel-aot-core` (and OpenAPI integration in `kestrel-aot-features-openapi`).
3. Verify with Spotless, full reactor `./mvnw clean verify`, and Pitest on `kestrel-core`.
