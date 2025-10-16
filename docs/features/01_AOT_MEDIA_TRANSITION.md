# Feature: Zero-Reflection Media with Avaje JsonB

## Vision
To replace the maintenance-heavy custom AOT processor with a mature, APT-based engine. This ensures zero-reflection, GraalVM-compatible JSON serialization that behaves identically on both HotSpot and Native Image, enforced by strict compile-time validation.

## Technical Rationale
Our previous custom JSON compiler was difficult to maintain and struggled with complex generic types. By pivoting to Avaje JsonB, we leverage a battle-tested generator that produces pure Java source code. 

Key benefits include:
*   **APT-Based**: Generates source code (`*JsonAdapter.java`) at compile-time.
*   **Reflection-Free**: The generated code uses direct constructors and accessors.
*   **Unified Runtime**: The exact same bytecode runs on HotSpot and GraalVM Native Image.
*   **Helidon Compatibility**: Bypasses Helidon's standard JSON-B support which relies on reflection when running on the JVM.

## Specification

### 1. Compile-Time Validation (`JsonAotValidationExtension`)
Enforces that any type used in a JSON context is explicitly annotated with `@Json`.

```java
// Logic for recursive unwrap of List<T>, Optional<T>, etc.
private void validateJsonContract(Element usageSite, TypeMirror typeMirror) {
    if (typeMirror.getKind() == TypeKind.DECLARED) {
        DeclaredType dt = (DeclaredType) typeMirror;
        String rawName = dt.asElement().toString();

        // Pass-through containers
        if (rawName.startsWith("java.util.List") || rawName.startsWith("java.util.Optional")) {
            for (TypeMirror arg : dt.getTypeArguments()) {
                validateJsonContract(usageSite, arg);
            }
            return;
        }

        // Check for @io.kestrel.json.Json
        boolean hasAnno = dt.asElement().getAnnotationMirrors().stream()
            .anyMatch(am -> am.getAnnotationType().toString().equals("io.kestrel.json.Json"));

        if (!hasAnno) {
            processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, "Missing @Json", usageSite);
        }
    }
}
```

### 2. Media Bridge (`AotJsonMediaSupport`)
Bridges Helidon's `MediaSupport` SPI to Avaje's `Jsonb` instance.

```java
public class AotJsonMediaSupport implements MediaSupport {
    private final Jsonb jsonb = Jsonb.builder().build();

    @Override
    public <T> T read(InputStream in, Type type, KestrelHeaders headers) {
        return jsonb.type(type).fromJson(in);
    }

    @Override
    public void write(OutputStream out, Object body, Type type, KestrelHeaders headers) {
        jsonb.type(type).toJson(body, out);
    }
}
```

## Implementation Plan
1.  **Core API**: Implement `@Json` in `kestrel-aot-media-json-api` as the unified marker for media selection.
2.  **Validation Extension**: Implement `JsonAotValidationExtension` to detect un-annotated types at build time.
3.  **Avaje Trigger**: Generate `AvajeJsonImports` class with `@Json.Import` to trigger the Avaje processor.
4.  **Media Bridge**: Implement `AotJsonMediaSupport` and register it via `ServiceLoader`.
5.  **Integration**: Update `kestrel-aot-example` to use annotated Records and verify reflection-free execution via JFR.
