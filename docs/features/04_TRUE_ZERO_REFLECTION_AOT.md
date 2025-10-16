# Feature: True Zero-Reflection AOT (Direct Adapter Invocation)

## Vision
To achieve the absolute maximum performance possible on the JVM, AOT mode must completely bypass all dynamic framework layers. The goal is to generate code that is as close to manual, optimized bytecode as possible, removing even the "metadata reflection" present in early bridge implementations.

## Technical Rationale
Current AOT implementations often "hand off" build-time known types to generic runtime bridges (like `res.ok(data, TypeReference)`). This forces the runtime to:
1.  Inspect the `TypeReference` class (Reflection).
2.  Search registries for a compatible provider (Lookup overhead).
3.  Wrap types in framework-specific objects (Allocation overhead).

True AOT knows the specific adapter needed at build-time and should invoke it directly.

To maintain modularity while enabling this tight coupling in generated code, we use a **compile-time SPI** pattern. The Core AOT processor delegates the generation of serialization code to media-specific modules (like JSON) via `ServiceLoader`.

## Specification

### 1. Escape Hatches
Expose raw streams to allow AOT code to bypass framework buffering:
*   `OutputStream KestrelResponse.outputStream()`
*   `InputStream KestrelRequest.inputStream()`

### 2. Modular Constants
*   `kestrel-core`: `HttpHeaderNames` (e.g., `CONTENT_TYPE`) and `MimeTypes` (e.g., `APPLICATION_JSON`).

### 3. Media Generation SPI
To decouple `kestrel-aot-core` from specific formats, we introduce the `MediaGenerator` interface.

*   **Location**: `kestrel-aot-core-api`
*   **Discovery**: `ServiceLoader` (Processor Path)

```java
public interface MediaGenerator {
    void init(ProcessingEnvironment env);
    boolean supports(TypeMirror type, List<? extends AnnotationMirror> annotations);
    
    // Generates the static field definition (e.g. private static final JsonType<T> ADAPTER_X = ...)
    Optional<FieldSpec> generateStaticField(String suggestedFieldName, TypeMirror type);
    
    // Generates the read call (e.g. ADAPTER_X.fromJson(req.inputStream()))
    CodeBlock generateRead(String fieldName, String requestVarName);
    
    // Generates the write call (e.g. ADAPTER_X.toJson(val, res.outputStream()))
    CodeBlock generateWrite(String fieldName, String responseVarName, CodeBlock valueExpression);
}
```

### 4. Discovery & Fail-Fast (Algorithm)
The AOT processor (`RouteAnnotationExtension`) scans all route parameters annotated with `@Body` and all non-void return types.

1.  **Hierarchy Collection**: The orchestrator scans **Parameter**, then **Method**, then **Class** for markers.
    *   It stops at the **first level** where one or more `@MediaMarker` annotations are found.
    *   It collects **all** markers at that level and passes them to the generators.
2.  **Resolution**: 
    *   **Explicit**: If markers are present, a generator claims support only if one of the markers belongs to it (e.g., `@Json` for `JsonMediaGenerator`).
    *   **Implicit (Fallback)**: If **no markers** are found in the entire hierarchy:
        *   `PlainMediaGenerator` (Core) claims **Strings and Primitives**.
        *   `JsonMediaGenerator` (JSON) **DOES NOT** claim POJOs automatically. It requires `@Json` or a similar marker.
3.  **Selection**: 
    *   If **zero** generators support the type: The build **fails** with a diagnostic error: *"No media support found for [Type]. Did you forget a media annotation (e.g. @Json) or a dependency?"*.
    *   If **exactly one** generator supports the type: That generator is selected.
    *   If **multiple** generators support the type: The build **fails** with a diagnostic error: *"Ambiguous media support for [Type]. Multiple generators claimed support."*

### 5. Zero-Reflection Code Generation (JSON Implementation)
The `JsonMediaGenerator` (in `kestrel-aot-media-json`) implements the SPI to generate direct calls to Avaje JsonB.

**Logic:**
*   **Trigger**: Supports types **only** if annotated with `@Json` (marked with `@MediaMarker`). 
*   **No Implicit Fallback**: To ensure predictability and avoid accidental serialization of internal objects, JSON AOT requires explicit intent via annotation.
*   **POJO Detection**: While `@Json` is required on the route, the generator still automatically detects the POJO type to generate the Avaje `Import` class, keeping the DTOs themselves annotation-free if desired.

**Example: Fully Optimized Generated Route Provider**
```java
public final class ApiRoutes_RouteProvider implements RouteProvider {
  // Build-time resolved adapters (Zero registry lookup at runtime)
  // Uses Avaje Types.listOf(...) to avoid anonymous inner classes
  private static final JsonType<List<Product>> LIST_PRODUCT_ADAPTER = 
      AotJsonRuntime.type(io.avaje.jsonb.Types.listOf(Product.class));

  @Override
  public void configure(Router router) {
    var controller = new ApiRoutes();
    router.get("/products/{id}", (req, res) -> {
        // 1. Static Parameter Parsing (Bypasses conversion services)
        long id = Long.parseLong(req.pathParam("id").orElseThrow());
        var productOpt = controller.getProductById(id);
        
        if (productOpt.isPresent()) {
            // 2. Direct Header & Stream Injection (Bypasses MediaSupport discovery)
            res.status(200).header(HttpHeaderNames.CONTENT_TYPE, MimeTypes.APPLICATION_JSON);
            LIST_PRODUCT_ADAPTER.toJson(productOpt.get(), res.outputStream());
        } else {
            res.status(404).send();
        }
    });
  }
}
```

### 6. Lean Core API
*   **Removed**: `TypeReference` is removed from `kestrel-core`.
*   **Testing**: `TypeReference` is moved to `kestrel-testing`.
*   **Methods**: `ok(obj, typeRef)` and `body(typeRef)` are removed from `KestrelRequest`/`KestrelResponse`.

## Implementation Plan
1.  **Low-Level API**: Add `inputStream()` and `outputStream()` to `KestrelRequest`/`KestrelResponse`.
2.  **API Cleanup**: Remove `TypeReference` and related methods from the public Core API. Move `TypeReference` to `kestrel-testing`.
3.  **Constants**: Implement `HttpHeaderNames` and `JsonMediaTypes` in their respective modules.
4.  **Runtime Helper**: Create `AotJsonRuntime` to manage the static Avaje `Jsonb` instance.
5.  **AOT SPI**: Create `io.kestrel.aot.api.MediaGenerator` interface in `kestrel-aot-core-api`.
6.  **Metadata Layer**: Create `@MediaMarker` meta-annotation.
7.  **JSON Generator**: Implement `JsonMediaGenerator` in `kestrel-aot-media-json`.
    *   Implement `supports` logic (Requires `@Json`).
    *   Implement code generation using `javapoet` and `AotJsonRuntime`.
    *   **Move JSON-specific tests** from `kestrel-aot-core` to `kestrel-aot-media-json`.
8.  **Core Generator Refactor**: Update `RouteAnnotationExtension` to use `ServiceLoader<MediaGenerator>` to delegate serialization logic.
    *   Implement **Hierarchy Collection Algorithm**.
    *   Implement Fail-Fast logic.
    *   Remove hardcoded JSON logic.
    *   Implement `PlainMediaGenerator` with String/Primitive fallback.
