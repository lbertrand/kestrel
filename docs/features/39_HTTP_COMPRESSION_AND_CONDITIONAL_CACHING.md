# Phase 39: HTTP Compression & ETag Conditional Caching

## 1. Vision

Public JSON APIs, OpenAPI documents, and static/semi-static read endpoints often transfer tens of kilobytes of repetitive text over mobile or cross-region links, and clients repeatedly re-fetch unchanged resources. Ad-hoc compression or `ETag` handling across controllers causes inconsistent `Vary` headers, buffered memory spikes, or broken `304 Not Modified` semantics.

Phase 39 adds **zero-reflection HTTP compression (`gzip` / `deflate`) and `ETag` / `Cache-Control` conditional caching** directly to `kestrel-core` and `kestrel-aot-core`, building on `FilterChain.next(KestrelRequest, KestrelResponse)` without adding external runtime dependencies or breaking virtual-thread streaming.

---

## 2. Technical Rationale

* **Zero-Reflection Filter & Thresholding**: `CompressionFilter` inspects `Accept-Encoding` (preferring `gzip`, then `deflate`), skips already-encoded responses, `204`/`304`, and `text/event-stream` SSE streams, buffers up to a configurable minimum threshold (default `1024` bytes) before engaging `GZIPOutputStream`/`DeflaterOutputStream`, and always emits `Vary: Accept-Encoding`.
* **Deterministic `ETag` & `304 Not Modified`**: `ETag` computes strong or weak (`W/"..."`) SHA-256-derived entity tags from byte/string payloads or explicit version keys, evaluates `If-None-Match` (including multi-tag lists and `*`), and short-circuits with `304 Not Modified` + `ETag` + `Cache-Control` while stripping the response body.
* **Compile-Time AOT Validation**: `@Compress` and `@CacheControl` in `kestrel-aot-core-api` are validated at build time by `kestrel-aot-core` (rejecting negative `maxAge`, `@Compress` on `@Sse` routes, or invalid directives) and emit direct filter/header code in `*_RouteProvider` / `*_AotApplication`.

---

## 3. Specification

### 3.1 Runtime (`kestrel-core` — `io.kestrel.http`)
* **`CompressionFilter implements KestrelFilter`**:
  * `CompressionFilter.builder()` with `minResponseBytes(int)` (default `1024`), `compressibleTypes(Set<String>)` (defaults to `application/json`, `text/*`, `application/javascript`, `application/xml`, `application/problem+json`), `gzipEnabled(boolean)`, `deflateEnabled(boolean)`.
  * `CompressionFilter.defaults()`.
* **`CacheControl` (immutable value object)**:
  * `CacheControl.noStore()`, `CacheControl.noCache()`, `CacheControl.publicMaxAge(Duration)`, `CacheControl.privateMaxAge(Duration)`, `staleWhileRevalidate(Duration)`, `mustRevalidate()`, `toHeaderValue()`.
* **`ETag` (immutable value object & helper)**:
  * `ETag.strong(String tag)`, `ETag.weak(String tag)`, `ETag.fromBytes(byte[] body)` / `ETag.fromString(String body)` (SHA-256 truncated hex), `matches(KestrelRequest request)` (`If-None-Match` parser), and `KestrelResponse.notModified(ETag, CacheControl)` / `Response.notModified(...)`.

### 3.2 AOT API & Processor (`kestrel-aot-core-api` & `kestrel-aot-core`)
* **`@Compress` (`io.kestrel.aot.annotations.Compress`)**: `@Target({ElementType.TYPE, ElementType.METHOD})`, `@Retention(RetentionPolicy.CLASS)`, `int minBytes() default 1024`.
* **`@CacheControl` (`io.kestrel.aot.annotations.CacheControl`)**: `@Target({ElementType.TYPE, ElementType.METHOD})`, `@Retention(RetentionPolicy.CLASS)`, `String maxAge() default ""`, `boolean isPublic() default false`, `boolean noStore() default false`, `boolean noCache() default false`, `boolean etag() default false`.
* **OpenAPI Integration (`kestrel-aot-features-openapi`)**: Documents `ETag`, `Cache-Control`, and `304 Not Modified` responses automatically when `@CacheControl(etag = true)` is present.

---

## 4. Implementation Plan

1. Add `CompressionFilter`, `CacheControl`, `ETag`, and `KestrelResponse` / `Response` conditional helpers in `kestrel-core` with unit and live Helidon tests (`>= 90%` JaCoCo, `>= 85%` Pitest).
2. Add `@Compress` and `@CacheControl` in `kestrel-aot-core-api` and compile-time validation + codegen in `kestrel-aot-core`, plus OpenAPI header/304 emission in `kestrel-aot-features-openapi`.
3. Verify with Spotless, Checkstyle, Error Prone/NullAway, ArchUnit, full reactor `./mvnw clean verify`, and Pitest.
