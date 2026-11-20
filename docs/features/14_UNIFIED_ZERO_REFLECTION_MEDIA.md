# Feature: Unified Zero-Reflection Media (`MediaCodec<T>`)

## Vision
Unify Kestrel's programmatic and AOT media handling onto a single, zero-reflection, compile-time architecture ("no magic, no reflection; AOT generates the exact same programmatic code without boilerplate"), using **Avaje JsonB `3.16`** hidden behind Kestrel's own `MediaCodec<T>` facade.

## Technical Rationale
Kestrel previously suffered from a paradigm split between its two execution modes:
*   **Programmatic (`kestrel-media-json`)** relied on reflection-based Jakarta JSON-B (Yasson) and dynamic runtime `MediaContext` lookups.
*   **AOT (`kestrel-aot-media-json`)** bypassed `MediaContext` and emitted direct calls to Avaje's `JsonType`, leaving programmatic users on reflection and exposing Avaje concepts in design drafts.

Unifying both modes under a Kestrel-owned `MediaCodec<T>` abstraction backed by **Avaje JsonB `3.16`** resolves this cleanly:
1.  **One Zero-Reflection Paradigm**: Programmatic handlers use explicit `MediaCodec<T>` / `MediaReader<T>` / `MediaWriter<T>` instances with zero reflection or runtime discovery lookups. AOT annotations simply generate that exact same programmatic boilerplate at compile time.
2.  **Facade Integrity (Rule 2)**: Avaje JsonB `3.16` provides mature, ~200 KB compile-time binding for Java records, collections, nested generics, `Optional`, and `java.time`. Using its `@Json.Import` bridge in `JsonAotValidationExtension`, user DTOs never import `io.avaje.*` annotations—only `@io.kestrel.json.Json` (or route-level `@Json`).
3.  **Triple-Module Symmetry (Rule 6)**: Preserves the strict three-module boundary:
    *   `kestrel-aot-media-json-api`: Public marker metadata (`@io.kestrel.json.Json`).
    *   `kestrel-aot-media-json`: AOT annotation processor bridging `@Json` routes/DTOs to Avaje `@Json.Import` and generating `MediaCodec<T>` fields and direct route calls.
    *   `kestrel-media-json`: Zero-reflection runtime wrapping Avaje JsonB behind `JsonCodec<T> implements MediaCodec<T>`, replacing Yasson completely.

---

## Specification

### 1. Core Zero-Reflection Media SPI (`kestrel-core`)
Introduce library-agnostic streaming reader/writer contracts in `io.kestrel.media`:

```java
public interface MediaReader<T> {
  T read(InputStream in);
}

public interface MediaWriter<T> {
  String contentType();
  void write(T value, OutputStream out);
}

public interface MediaCodec<T> extends MediaReader<T>, MediaWriter<T> {}
```

Add explicit, zero-lookup overloads on `KestrelRequest` and `KestrelResponse`:

```java
// KestrelRequest
<T> T body(MediaReader<T> reader);

// KestrelResponse
void send(T body, MediaWriter<T> writer);
void ok(T body, MediaWriter<T> writer);
void created(T body, MediaWriter<T> writer);
void created(T body, MediaWriter<T> writer, String location);
void badRequest(T body, MediaWriter<T> writer);
void notFound(T body, MediaWriter<T> writer);
```

These overloads set `Content-Type` from `writer.contentType()` and stream directly without invoking `MediaContext` or runtime reflection.

### 2. Zero-Reflection JSON Runtime (`kestrel-media-json`)
Replace reflection-based Yasson and `jakarta.json.bind-api` with `JsonCodec<T>` implementing `MediaCodec<T>`, backed by a single shared Avaje `Jsonb` instance (`Avaje JsonB 3.16`), alongside `JsonTypes` wrapping `io.avaje.jsonb.Types`:

```java
public final class JsonCodec<T> implements MediaCodec<T> {
  public static <T> JsonCodec<T> of(Class<T> type) { ... }
  public static <T> JsonCodec<T> of(Type type) { ... }
  public static <E> JsonCodec<List<E>> listOf(Class<E> elementType) { ... }
  public static <E> JsonCodec<List<E>> listOf(Type elementType) { ... }
  public static <E> JsonCodec<Set<E>> setOf(Class<E> elementType) { ... }
  public static <E> JsonCodec<Set<E>> setOf(Type elementType) { ... }
  public static <V> JsonCodec<Map<String, V>> mapOf(Class<V> valueType) { ... }
  public static <V> JsonCodec<Map<String, V>> mapOf(Type valueType) { ... }
}
```

### 3. AOT Code Generation (`kestrel-aot-media-json`)
*   `kestrel-aot-media-json` operates strictly as a compile-time annotation processor (`provided` scope) and is not needed at runtime.
*   `JsonAotValidationExtension` scans `@io.kestrel.json.Json` DTOs (non-controller types) and route signatures (`@Body` parameters and return types) to emit `AvajeJsonImports` (`@io.avaje.jsonb.Json.Import(...)`).
*   `JsonMediaGenerator` emits `private static final MediaCodec<T>` fields initialized via `JsonCodec.of(...)` and `JsonTypes` inside generated `*_RouteProvider` classes, and generates direct calls to the same public programmatic `KestrelRequest` / `KestrelResponse` methods (`req.body(FIELD)`, `res.send(value, FIELD)`)—never referencing `io.avaje.*` types in generated route providers or user-facing APIs.
*   Legacy runtime/reflection abstractions (`MediaSupport`, `MediaContext`, `AotJsonMediaSupport`, `AotJsonRuntime`, `KestrelHeaders`, `TypeReference`) are removed completely.

### 4. Programmatic vs. AOT Parity
Both styles execute identical zero-reflection code at runtime:

```java
// Handwritten Programmatic Mode (zero magic, zero reflection):
@Json public record CreateProductRequest(String name, double price) {}
@Json public record Product(long id, String name, double price) {}

private static final MediaCodec<CreateProductRequest> CREATE_PRODUCT_REQ_CODEC =
    JsonCodec.of(CreateProductRequest.class);
private static final MediaCodec<Product> PRODUCT_CODEC = JsonCodec.of(Product.class);

router.post("/products", (req, res) -> {
  var input = req.body(CREATE_PRODUCT_REQ_CODEC);
  var created = service.create(input);
  res.created(created, PRODUCT_CODEC);
});
```

```java
// Equivalent AOT Controller:
@Path("/products")
public class ApiRoutes {
  @Post
  @Json
  public Product createProduct(@Body CreateProductRequest input) {
    return service.create(input);
  }
}

// AOT-Generated RouteProvider invokes the exact same programmatic API:
private static final MediaCodec<CreateProductRequest> CREATE_PRODUCT_REQUEST_ADAPTER =
    JsonCodec.of(CreateProductRequest.class);
private static final MediaCodec<Product> PRODUCT_ADAPTER =
    JsonCodec.of(Product.class);

router.post("/products", (req, res) -> {
  var productRequest = req.body(CREATE_PRODUCT_REQUEST_ADAPTER);
  res.status(201);
  res.send(controller.createProduct(productRequest), PRODUCT_ADAPTER);
});
```

---

## Implementation Plan

### Step 1: Platform Baseline Upgrade (Completed)
1.  Upgraded `helidon.version` (`4.3.3` -> `4.5.7` LTS) and `avaje-jsonb.version` (`3.9` -> `3.16`) in root `pom.xml`.
2.  Verified compilation, Spotless, Checkstyle, Enforcer, tests, and JaCoCo gates on Java 25 LTS.

### Step 2: Core Media Codec SPI (`kestrel-core`) (Completed)
1.  Added `MediaReader<T>`, `MediaWriter<T>`, and `MediaCodec<T>` in `io.kestrel.media`.
2.  Added explicit `MediaReader<T>` / `MediaWriter<T>` overloads to `KestrelRequest`, `KestrelResponse`, and their Helidon adapter implementations, and removed legacy `MediaSupport`, `MediaContext`, `DefaultMediaContext`, `HelidonMediaSupportAdapter`, and `KestrelHeaders`.
3.  Added `HelidonKestrelMediaCodecTest` and updated unit tests covering status codes, `Content-Type` header assignment, and error propagation.

### Step 3: Zero-Reflection JSON Runtime (`kestrel-media-json`) (Completed)
1.  Refactored `kestrel-media-json` from Yasson reflection to `JsonCodec<T>` + `JsonTypes` backed by Avaje JsonB `3.16`.
2.  Removed `yasson` and `jakarta.json.bind-api` dependencies from root and module POMs along with `META-INF/services/io.kestrel.media.MediaSupport` and Helidon `MediaSupportProvider` registrations.
3.  Replaced `JsonMediaSupportTest` with `JsonCodecTest` and updated `InvalidJsonTest`.

### Step 4: Unified AOT Codec Generation (`kestrel-aot-media-json`) (Completed)
1.  Updated `JsonAotValidationExtension` and `JsonMediaGenerator` to emit `AvajeJsonImports`, `MediaCodec<T>` / `JsonCodec.of(...)` fields, and direct programmatic `req.body(codec)` / `res.send(val, codec)` calls; removed `AotJsonRuntime` and `AotJsonMediaSupport`.
2.  Removed runtime `avaje-jsonb` and `kestrel-aot-media-json` dependencies from user example modules (`kestrel-aot-media-json` runs as a `provided` compile-time annotation processor).
3.  Updated compile-testing suites (`kestrel-aot-core`, `kestrel-aot-media-json`) for Checkstyle and Facade Integrity compliance.

### Step 5: Example, Testing & Benchmark Migration (Completed)
1.  Migrated `kestrel-testing` (`TypeReference` removed; explicit `MediaWriter<T>` / `MediaReader<T>` APIs), `kestrel-example`, and `kestrel-aot-example` to `MediaCodec<T>` / `JsonCodec<T>`.
2.  Reordered reactor modules in root `pom.xml` so AOT processors always build before `kestrel-example` and `kestrel-aot-example`.
3.  Verified `./mvnw clean verify` passes across all 15 reactor projects on Java 25 (`204` tests, `0` failures, `0` skipped, `0` Checkstyle violations, and JaCoCo coverage gates met on all 7 gated modules).

### Verification & Benchmark Results
*   **Full Reactor Verification**: `204` tests passing (`kestrel-core`: 83, `kestrel-media-json`: 9, `kestrel-testing`: 31, `kestrel-features-static-files`: 6, `kestrel-aot-core`: 21, `kestrel-aot-media-json`: 15, `kestrel-aot-testing`: 1, `kestrel-example`: 22, `kestrel-aot-example`: 16), Spotless clean, 0 Checkstyle violations, and JaCoCo `>= 90%` line / `>= 80%` complexity coverage met.
*   **Gatling JSON Comparison (`62,510` requests, `0` errors, `781.38 req/s`)**:
    *   **Pre-Phase 14 Programmatic (Yasson)**: `234.67 GB` est. allocated (`3,936.4 KB/req`), `1,116` GCs (`760.95 ms` total pause), latency `mean 4 ms`, `p95 5 ms`, `p99 7 ms`, `max 299 ms`.
    *   **Post-Phase 14 Programmatic (`MediaCodec<T>`)**: `~79.0–79.2 GB` est. allocated (`~1,325–1,328 KB/req`, ~3x reduction), `539–544` GCs (`323.22 ms` / `397.59 ms` pause); uncontended latency (`20261120_151045`) `mean 2 ms`, `p95 3 ms`, `p99 5 ms`, `max 239 ms`.
    *   **Post-Phase 14 AOT (`MediaCodec<T>`, `-Xms256m -Xmx256m`, `20261120_152513`)**: `79.38 GB` est. allocated (`1,331.5 KB/req`), `538` GCs (`332.72 ms` pause), `11.24 MB` avg live heap after GC, latency `mean 3 ms`, `p95 3 ms`, `p99 5 ms`, `max 33 ms`.
