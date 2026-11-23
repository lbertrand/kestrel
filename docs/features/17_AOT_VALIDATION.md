# Feature: AOT Type-Safe Request Validation

## Vision
Enable declarative, JSR-380-compatible bean and parameter validation (`@Valid`, `@NotNull`, `@NotBlank`, `@Min`, `@Max`, `@Size`, `@Pattern`, etc.) via build-time code generation so Kestrel applications validate request DTOs and parameters with zero runtime reflection and zero Hibernate Validator startup overhead.

## Technical Rationale
Traditional runtime bean validation relies heavily on reflection, metadata caches, and expression evaluation on every request. Generating direct boolean validation branches at compile time eliminates reflection completely, improves startup and tail latency, and integrates naturally with Kestrel's `*_RouteProvider` code generation and `KestrelConstraintException` / RFC 9457 `ProblemDetail` error responses.

## Specification

### 1. Declarative Facade (`kestrel-aot-features-validation-api`)
*   Support standard Jakarta Bean Validation annotations (`@Valid`, `@NotNull`, `@NotBlank`, `@NotEmpty`, `@Min`, `@Max`, `@Size`, `@Pattern`, `@Positive`, `@PositiveOrZero`, `@Email`) or Kestrel's Triple-Module validation API.
*   Route methods mark `@Body`, `@QueryParam`, or `@PathParam` parameters with `@Valid` (or constraint annotations directly).

### 2. Compile-Time Code Generation (`kestrel-aot-features-validation` / `kestrel-aot-core`)
*   Scan constrained records/POJOs at compile time and generate direct `<Type>_Validator` classes (plus compile-time errors on unsupported constraint types/targets).
*   Generated `*_RouteProvider` invokes the generated validator directly before calling the controller method:
    ```java
    var body = PRODUCT_CODEC.read(req);
    CreateProductRequest_Validator.validate(body); // Direct generated boolean checks
    ```
*   On failure, throws `KestrelConstraintException` containing structured violation details (field path, rejected rule, message).

### 3. Programmatic Parity (`kestrel-features-validation`)
*   Provide lightweight programmatic `Validator<T>` / fluent validation primitives so programmatic routes can enforce the same `KestrelConstraintException` contract without annotation processing.

## Implementation Plan
1.  **Triple-Module Setup**: Create `kestrel-features-validation`, `kestrel-aot-features-validation-api`, and `kestrel-aot-features-validation`.
2.  **Compile-Time Validator Generator**: Emit zero-reflection `<Record>_Validator` classes and compile-time diagnostics for invalid constraint annotations.
3.  **Route Integration**: Hook `@Valid` parameter validation into `RouteAnnotationExtension` via `KestrelAotExtension` / direct generated calls.
4.  **Verification**: `compile-testing` unit tests, integration tests (with and without Phase 7 `ProblemDetail` mapping), and 90%+ coverage.
