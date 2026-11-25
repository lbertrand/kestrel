# Feature: AOT Zero-Reflection Record Mapping

## Vision
Provide zero-reflection, compile-time Java 25 `record`-to-`record` mapping (`@Mapper` / `@Mapping` + programmatic `RecordMapper<S, T>`) so services get effortless, type-safe conversion between strictly separated persistence models (`@RowMapped` / `@Table`) and HTTP wire DTOs (`@Json`) with zero boilerplate and zero runtime reflection.

## Technical Rationale
Phase 23 enforces strict compile-time separation between persistence records (`@PersistenceMarker`) and API media DTOs (`@MediaMarker`), preventing accidental DB over-fetching and API over-exposure. While small `from(...)` factories work for 2–3 field records, wider production records make hand-written mapping verbose.

Existing external mappers either rely on runtime reflection/bytecode lookups (`Mappers.getMapper(...)`) or lack native integration with Kestrel's `@Singleton` DI graph and `@MockBean` slice testing. Because Kestrel targets immutable Java 25 `record`s (rather than mutable JavaBeans or arbitrary object graphs), a focused compile-time generator remains tiny, transparent, and 100% reflection-free.

## Specification

### 1. Symmetrical Triple-Module Architecture
*   **`kestrel-features-mapping`**: Programmatic runtime functional SPI:
    *   `RecordMapper<S, T>` (`@FunctionalInterface`) with `T map(S source)` plus default helpers `mapList(List<S>)`, `mapSet(Set<S>)`, `mapOptional(Optional<S>)`, and `andThen(RecordMapper<T, R>)`.
*   **`kestrel-aot-features-mapping-api`**: Metadata annotations (`@Retention(RetentionPolicy.SOURCE)`):
    *   `@Mapper` (`@Target(ElementType.TYPE)`) with optional collaborator mappers (`Class<?>[] uses() default {}`).
    *   Repeatable `@Mapping(target, source, constant, defaultExpression, ignore)` (`@Target(ElementType.METHOD)`) and `@Mappings` container.
*   **`kestrel-aot-features-mapping`**: Compile-time processor (`MapperAotExtension` + `MapperSpecAnalyzer` + `MapperClassGenerator`):
    *   Generates `@Singleton public final class <Interface>_Impl implements <Interface>` in `generateInitial()` so `BeanGraphPlanner` wires mappers into controllers automatically and `@KestrelAotTest` can override them with `@MockBean`.
    *   Also emits `public static final <Interface>_Impl INSTANCE` when the mapper has no collaborator dependencies, allowing direct static/programmatic reuse.
    *   Depends only on `kestrel-aot-core-api` and `kestrel-aot-features-mapping-api` (zero cross-feature coupling to JSON or JDBC).

### 2. Supported Mapping Shapes
```java
@Mapper
public interface NoteMapper {

  NoteResponse toResponse(NoteRow row);

  List<NoteResponse> toResponses(List<NoteRow> rows);

  Optional<NoteResponse> toResponse(Optional<NoteRow> row);

  NewNote toNewNote(CreateNoteRequest request);

  // Multi-source mapping (matches direct param names and param.component paths)
  NoteResponse toResponse(long id, CreateNoteRequest request);

  @Mapping(source = "title", target = "headline")
  NoteHeadlineResponse toHeadline(NoteSummaryRow row);
}
```
*   **Single-source & multi-source**: Resolves target `record` components by exact name, `@Mapping(source = "...")` (including `param.component` paths), or direct parameter name in multi-argument methods. Extra source fields (such as internal DB columns like `passwordHash`) are safely omitted.
*   **Container lifting**: Automatically lifts `List<S> -> List<T>`, `Set<S> -> Set<T>`, and `Optional<S> -> Optional<T>` using a matching element mapping method on the same `@Mapper` (or direct element mapping if both `S` and `T` are records).
*   **`Optional<X>` $\leftrightarrow$ nullable `X`**: Automatically wraps `Optional.ofNullable(...)` or unwraps `.orElse(null)` when source and target differ only by `Optional` wrapping.
*   **Nested records & custom hooks**: Delegates nested record components to sibling `@Mapper` methods, collaborator mappers listed in `@Mapper(uses = ...)` (injected via `@Inject`), or `default` methods on the interface.
*   **Constants & ignores**: Supports `@Mapping(target = "...", constant = "...")` and `@Mapping(target = "...", ignore = true)` (for `Optional` or `@Nullable` target components).

### 3. Compile-Time Safety Guardrails
*   **No silent unmapped fields**: If any target record component cannot be resolved from source components, parameters, `@Mapping`, or `ignore = true`, `javac` fails with a clear compile error naming the unmapped component.
*   **Type compatibility**: Emits a `javac` error if a source expression type is not assignable to the target component type and no conversion/nested mapping method applies.
*   **Null safety**: Single-source record/container methods return `null` (or `List.of()` / `Optional.empty()`) safely when given `null` inputs, or validate required primitives cleanly.

## Implementation Plan
1.  Register `kestrel-features-mapping`, `kestrel-aot-features-mapping-api`, and `kestrel-aot-features-mapping` in root `pom.xml` and `kestrel-architecture-tests`.
2.  Implement `RecordMapper<S, T>` in `kestrel-features-mapping` and `@Mapper` / `@Mapping` / `@Mappings` in `kestrel-aot-features-mapping-api`.
3.  Implement `MapperAotExtension`, `MapperSpecAnalyzer`, and `MapperClassGenerator` in `kestrel-aot-features-mapping` with compile-testing and runtime execution tests (targeting >= 90% line / 80% complexity JaCoCo coverage and Checkstyle/NullAway compliance).
4.  Adopt `NoteMapper` in `kestrel-aot-example` (`NotesRoutes`) and `RecordMapper` in `kestrel-example` (`NoteRoutes`), plus `@KestrelAotTest` slice test coverage.
