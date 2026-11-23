# Feature: AOT Type-Safe Request Validation

## Vision
Enable declarative, zero-reflection bean and parameter validation (`@Valid`, `@NotNull`, `@NotBlank`, `@NotEmpty`, `@Size`, `@Min`, `@Max`, `@Positive`, `@PositiveOrZero`, `@Pattern`, `@Email`) via build-time code generation so Kestrel applications validate request DTOs and parameters with zero runtime reflection and zero Hibernate Validator startup overhead.

## Technical Rationale
Traditional runtime bean validation relies heavily on reflection, metadata caches, and expression evaluation on every request. Generating direct boolean validation branches at compile time eliminates reflection completely, allocates zero objects on valid requests, and throws `KestrelConstraintException` with structured `ConstraintViolation` details that compose cleanly with Phase 7's RFC 9457 `ProblemDetail`.

## Specification

### 1. Declarative Facade (`kestrel-aot-features-validation-api`)
*   Package `io.kestrel.aot.validation` provides source-retained annotations: `@Valid`, `@NotNull`, `@NotBlank`, `@NotEmpty`, `@Size`, `@Min`, `@Max`, `@Positive`, `@PositiveOrZero`, `@Pattern`, and `@Email`.
*   Route methods mark `@Body`, `@QueryParam`, or `@PathParam` parameters with `@Valid` and/or direct constraint annotations.

### 2. Compile-Time Code Generation (`kestrel-aot-features-validation` & `kestrel-aot-core-api`)
*   `ValidationAotExtension` generates zero-reflection `<Type>_Validator implements Validator<Type>` classes with direct record accessor or POJO getter calls, recursive `@Valid` nested object/collection cascading, pre-compiled `Pattern` fields, and compile-time error diagnostics for invalid constraint/type combinations.
*   `ValidationParameterGenerator` implements `ParameterValidatorGenerator` (`kestrel-aot-core-api`) so `RouteAnnotationExtension` emits direct `<Type>_Validator.validateOrThrow(...)` and parameter constraint checks directly inside `*_RouteProvider`.

### 3. Programmatic Parity (`kestrel-features-validation`)
*   Provides `Validator<T>`, `Validation.of(...)`, `Validation.check()` (`ValidationContext`), and `Validation.isValidEmail(...)` with lazy `ArrayList<ConstraintViolation>` allocation so programmatic routes share the exact same `KestrelConstraintException` contract.

## Implementation Plan
1.  **Triple-Module Setup**: Create `kestrel-features-validation`, `kestrel-aot-features-validation-api`, and `kestrel-aot-features-validation`, plus `ParameterValidatorGenerator` SPI in `kestrel-aot-core-api`.
2.  **Compile-Time Validator Generator**: Implement `ValidationAotExtension`, `ValidatorClassGenerator`, `ConstraintCodegen`, and `ValidationParameterGenerator`.
3.  **Route Integration**: Hook `ParameterValidatorGenerator` into `RouteAnnotationExtension`.
4.  **Verification**: Unit tests in `kestrel-features-validation`, `compile-testing` tests in `kestrel-aot-features-validation`, and integration tests in `kestrel-example` and `kestrel-aot-example` with 90%+ coverage.
