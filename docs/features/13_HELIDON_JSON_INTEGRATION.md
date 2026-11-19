# Feature: Helidon JSON Integration & Evaluation

> **Evaluation Outcome (Decision: Option A Selected)**
> *   **Adopted**: Upgrading Kestrel's platform baseline to **Helidon `4.5.7` LTS** on **Java 25 LTS**.
> *   **Not Adopted**: Replacing Avaje JsonB or Yasson with `helidon-json-binding` / `helidon-json-codegen`. Two architectural blockers emerged during evaluation:
>     1.  `helidon-json-binding` has **no reflection fallback** for unannotated classes, breaking unannotated programmatic usage.
>     2.  `helidon-json-codegen` has **no `@Json.Import` equivalent** and requires `@io.helidon.json.binding.Json.Entity` directly on DTOs, which violates **Rule 2 (Facade Integrity)**.
> *   **Decision**: Proceed with **Option A** — standardize both Programmatic and AOT modes on **Avaje JsonB `3.16`** hidden behind Kestrel's unified, zero-reflection `MediaCodec<T>` facade (see [`14_UNIFIED_ZERO_REFLECTION_MEDIA.md`](./14_UNIFIED_ZERO_REFLECTION_MEDIA.md)). Building a Kestrel-owned code generator directly on low-level streaming `io.helidon.json:helidon-json` remains an optional future benchmark experiment.

## Vision
To evaluate and integrate Helidon's native compile-time JSON framework (`io.helidon.json.binding` & `io.helidon.json`, introduced in Helidon 4.4.0) into Kestrel. This aligns Kestrel's zero-reflection media architecture with native Helidon Níma virtual-thread primitives, eliminating third-party dependencies while strictly preserving Kestrel's facade integrity (`@io.kestrel.json.Json`) and the Triple-Module pattern.

## Technical Rationale
Helidon 4.4.0 introduced **Helidon JSON** ("Fast JSON Without Furious Runtime Code" by David Král), designed specifically for modern Java, virtual threads, and GraalVM Native Image.

Key architectural characteristics:
*   **Compile-Time Generation**: Annotation processor (`helidon-json-codegen`) inspects `@Json.Entity` classes at build time and emits readable, debuggable Java source code converters (`JsonConverter<T>`).
*   **Zero Runtime Reflection**: Eliminates all reflection, runtime bytecode manipulation, and classpath scanning.
*   **Virtual-Thread Native**: Engineered specifically for Helidon's Níma server engine, avoiding carrier thread pinning and utilizing Scoped Values with zero-allocation buffer recycling.
*   **Unified Vendor Stack**: Replaces external JSON engines (such as Avaje JsonB in AOT and Yasson/JSON-B in reflection mode) with first-party Helidon components.

### Fit Within Kestrel's Architectural Rules
*   **No Runtime Reflection (Rule 1)**: Helidon JSON generates pure Java converters at compile-time, adhering strictly to Kestrel's zero-reflection mandate.
*   **Facade Integrity (Rule 2)**: User code remains 100% decoupled from Helidon JSON. Users continue annotating controllers and DTOs with `@io.kestrel.json.Json`. Kestrel's AOT processor bridges this to Helidon's codegen.
*   **Direct Invocation Rule (Rule 7)**: Generated route providers invoke the generated `JsonConverter` directly via raw `InputStream` and `OutputStream`, bypassing any runtime lookup registries.
*   **Triple-Module Modularity (Rule 6)**: The integration naturally adheres to:
    *   `kestrel-aot-media-json-api` (Metadata / facade annotations).
    *   `kestrel-aot-media-json` (AOT code generator targeting Helidon JSON converters).
    *   `kestrel-media-json` (Runtime/Programmatic media provider using Helidon JSON binding).

---

## Specification

### 1. Module Mapping

| Kestrel Module | Current Implementation | Helidon JSON Proposed Implementation |
| :--- | :--- | :--- |
| `kestrel-aot-media-json-api` | `@io.kestrel.json.Json` with `@MediaMarker` | **Unchanged**. Keeps the public facade intact. |
| `kestrel-aot-media-json` | `JsonMediaGenerator` generating Avaje `JsonType` calls | Generates direct calls to Helidon's generated `JsonConverter<T>` or `JsonBinding`. |
| `kestrel-media-json` | `jakarta.json.bind` (Yasson reflection) | Uses `io.helidon.http.media:helidon-http-media-json-binding`. |

### 2. Direct Invocation Model (AOT)

In AOT mode, `JsonMediaGenerator` will generate direct calls to the pre-compiled Helidon converters:

```java
public final class ProductController_RouteProvider implements RouteProvider {

  // Compile-time resolved converter (Zero runtime discovery lookup)
  private static final JsonConverter<Product> PRODUCT_CONVERTER = 
      AotHelidonJsonRuntime.converter(Product.class);

  @Override
  public void configure(Router router) {
    var controller = new ProductController();
    router.get("/products/{id}", (req, res) -> {
      long id = Long.parseLong(req.pathParam("id").orElseThrow());
      var product = controller.get(id);
      
      res.status(200).header(HttpHeaderNames.CONTENT_TYPE, MimeTypes.APPLICATION_JSON);
      PRODUCT_CONVERTER.serialize(product, res.outputStream());
    });
  }
}
```

### 3. Comparison Matrix: Helidon JSON vs. Avaje JsonB

| Dimension | Avaje JsonB (Current) | Helidon JSON (Candidate) |
| :--- | :--- | :--- |
| **Dependency Source** | Third-party (`io.avaje`) | **First-party** (part of Helidon ecosystem) |
| **Virtual Thread Optimization** | Good (standard stream I/O) | **Native** (designed for Helidon Níma buffer pools) |
| **Maturity & Edge Cases** | High (polymorphism, custom adapters, deep nested generics) | Emerging (introduced in Helidon 4.4.0) |
| **GraalVM Native Image** | Full support (zero reflection) | Full support (zero reflection) |
| **Programmatic Unification** | Distinct from runtime `kestrel-media-json` | Can unify both AOT and Programmatic stacks |

### 4. Prerequisites
*   **Helidon Upgrade**: Upgrade `helidon.version` in root `pom.xml` from `4.3.3` to `4.4.0+`.
*   **Compiler Compatibility**: Validate that Helidon 4.4.0+ compiles cleanly under Java 25 (`<maven.compiler.release>25</maven.compiler.release>`).

---

## Implementation Plan

### Step 1: Platform Upgrade Spike
1.  Bump `<helidon.version>` in `pom.xml` to `4.4.0` (or latest stable 4.4.x).
2.  Verify compilation and test suite across all current modules.

### Step 2: Feature Parity & Evaluation Spike
1.  Evaluate `helidon-json-binding` and `helidon-json-codegen` on:
    *   Java records with primitive, boxed, and String components.
    *   Collections (`List<T>`, `Set<T>`, `Map<String, T>`).
    *   Nested records and optional fields.
    *   Custom serialization attributes (naming strategies, ignored properties).
2.  Assess whether `helidon-json-codegen` can be triggered directly from Kestrel's `@io.kestrel.json.Json` annotation or requires an intermediary annotation bridge.

### Step 3: Programmatic Media Modernization (`kestrel-media-json`)
1.  Replace reflection-heavy Yasson in `kestrel-media-json` with `helidon-http-media-json-binding`.
2.  Validate existing integration tests (`JsonMediaSupportTest`, `InvalidJsonTest`).

### Step 4: AOT Generator Adapter (`kestrel-aot-media-json`)
1.  Implement `HelidonJsonMediaGenerator` implementing `MediaGenerator` SPI.
2.  Verify zero-reflection compliance and generated source code readability.
3.  Add regression and unit tests under `kestrel-aot-media-json`.

### Step 5: Benchmarking & Decision Gate
1.  Run Gatling benchmarks in `kestrel-performance-tests` comparing Avaje JsonB vs Helidon JSON under heavy virtual thread concurrency.
2.  Make formal decision on whether to completely replace Avaje JsonB or maintain pluggable dual-engine support.
