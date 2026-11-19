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
Replace reflection-based Yasson and `jakarta.json.bind-api` with `JsonCodec<T>` implementing `MediaCodec<T>`, backed by Avaje JsonB `3.16`:

```java
public final class JsonCodec<T> implements MediaCodec<T> {
  // Wraps a pre-resolved Avaje JsonType<T> without exposing io.avaje.* in public KestrelRequest/Response signatures
}
```

### 3. AOT Code Generation (`kestrel-aot-media-json`)
*   `JsonAotValidationExtension` continues scanning `@io.kestrel.json.Json` DTOs and route signatures (`@Body` parameters and return types) to emit `AvajeJsonImports` (`@io.avaje.jsonb.Json.Import(...)`).
*   For `@Json`-annotated DTOs (and route types), AOT generates `*_JsonCodec` helpers (or `private static final MediaCodec<T>` fields in generated `RouteProvider` classes).
*   `JsonMediaGenerator` emits direct calls to the exact same public programmatic `KestrelRequest` / `KestrelResponse` methods—never referencing `io.avaje.*` types in `KestrelResponse` or user-facing APIs.

### 4. Programmatic vs. AOT Parity
Both styles execute identical zero-reflection code at runtime:

```java
// Handwritten Programmatic Mode (zero magic, zero reflection):
router.post("/products", (req, res) -> {
  var input = req.body(CreateProductRequest_JsonCodec.INSTANCE);
  var created = service.create(input);
  res.created(created, Product_JsonCodec.INSTANCE);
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
private static final MediaCodec<CreateProductRequest> CREATE_PRODUCT_REQ_CODEC = ...;
private static final MediaCodec<Product> PRODUCT_CODEC = ...;

router.post("/products", (req, res) -> {
  var input = req.body(CREATE_PRODUCT_REQ_CODEC);
  var result = controller.createProduct(input);
  res.created(result, PRODUCT_CODEC);
});
```

---

## Implementation Plan

### Step 1: Platform Baseline Upgrade
1.  Upgrade `helidon.version` (`4.3.3` -> `4.5.7` LTS) and `avaje-jsonb.version` (`3.9` -> `3.16`) in root `pom.xml`.
2.  Verify compilation, Spotless, Checkstyle, Enforcer, tests, and JaCoCo gates across all 14 modules on Java 25 LTS.

### Step 2: Core Media Codec SPI (`kestrel-core`)
1.  Add `MediaReader<T>`, `MediaWriter<T>`, and `MediaCodec<T>` in `io.kestrel.media`.
2.  Add explicit `MediaReader<T>` / `MediaWriter<T>` overloads to `KestrelRequest`, `KestrelResponse`, and their Helidon adapter implementations.
3.  Add unit tests covering status codes, `Content-Type` header assignment, and error propagation.

### Step 3: Zero-Reflection JSON Runtime (`kestrel-media-json`)
1.  Refactor `kestrel-media-json` from Yasson reflection to an Avaje JsonB-backed `JsonCodec<T>` runtime implementing `MediaCodec<T>`.
2.  Remove `yasson` and `jakarta.json.bind-api` dependencies from root and module POMs.
3.  Update unit and integration tests (`JsonMediaSupportTest`, `InvalidJsonTest`, `JsonCodecTest`).

### Step 4: Unified AOT Codec Generation (`kestrel-aot-media-json`)
1.  Update `JsonAotValidationExtension` and `JsonMediaGenerator` to emit `MediaCodec<T>` / `*_JsonCodec` wrappers and direct programmatic `req.body(codec)` / `res.ok(val, codec)` calls.
2.  Minimize or eliminate direct `avaje-jsonb` dependency leakage in user applications where feasible.
3.  Add compile-testing and unit tests verifying generated code compliance with Checkstyle and Facade Integrity.

### Step 5: Example, Testing & Benchmark Migration
1.  Migrate `kestrel-example`, `kestrel-aot-example`, `kestrel-testing`, and `kestrel-performance-tests` to the unified zero-reflection model.
2.  Verify full `./mvnw clean verify` passing with `>= 90%` line coverage and `>= 80%` complexity coverage.
