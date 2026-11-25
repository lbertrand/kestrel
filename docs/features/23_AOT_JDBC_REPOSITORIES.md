# Feature: AOT JDBC Repositories & Record Binding

## Vision
Bring the same compile-time ergonomics as `@Json` to relational database access: bind Java `record` types both **from** and **to** SQL with zero runtime reflection, zero dynamic proxies, and zero ORM session magic—offering both explicit SQL `@Repository` interfaces and optional single-table `@Table` / `@Id` CRUD, while **enforcing strict compile-time separation between persistence models and `@Json` API DTOs** so services neither over-fetch from the database nor over-expose internal columns over HTTP.

## Technical Rationale
Phase 9 (`Database` + `@RowMapped`) already handles DB $\rightarrow$ `record` mapping without reflection, but developers still hand-write positional `?` parameters, manual record component unpacking (`note.title(), note.body()`), and `*_RowMapper.INSTANCE` boilerplate on every query. Generating concrete `*_Impl` repository classes at compile time validates `:named` / `:param.field` SQL placeholders against method parameters during `javac`, emits direct `Database` / `QueryOperations` calls, and preserves 100% transparency.

Equally important, traditional Spring/JPA applications frequently reuse the same class/record for both database mapping and REST JSON serialization. That coupling leads to two common bugs:
1. **API over-exposure**: internal columns or schema changes leak directly into HTTP responses.
2. **Database over-fetching**: `SELECT *` or wide entity models fetch columns the endpoint never uses.

Because Kestrel owns both the persistence boundary (`@PersistenceMarker` on `@RowMapped`, `@Table`) and the HTTP/media boundary (`@MediaMarker` on `@Json`, `@Text`) at compile time, `kestrel-aot-core` and `kestrel-aot-features-jdbc` can enforce strict boundary separation and SQL projection hygiene directly during `javac`—with **zero cross-feature dependencies** between `kestrel-aot-media-json` and `kestrel-aot-features-jdbc`.

## Specification

### 1. Explicit SQL Repositories (`@Repository`)
Extend `kestrel-aot-features-jdbc-api` with `@Repository`, `@Query(String value)`, `@Insert(String value)`, `@Update(String value)`, and `@Delete(String value)`:
```java
// Persistence projection records (NO @Json allowed)
@RowMapped
public record NoteRow(long id, String title, @Column("note_body") String body) {}

@RowMapped
public record NoteSummaryRow(long id, String title) {}

public record NewNote(String title, String body) {}

@Repository
public interface NoteRepository {

  @Query("SELECT id, title, note_body FROM notes ORDER BY id")
  List<NoteRow> findAll();

  @Query("SELECT id, title FROM notes ORDER BY id")
  List<NoteSummaryRow> findAllSummaries();

  @Query("SELECT id, title, note_body FROM notes WHERE id = :id")
  Optional<NoteRow> findById(long id);

  @Insert("INSERT INTO notes (title, note_body) VALUES (:title, :body)")
  long insert(NewNote note);

  @Update("UPDATE notes SET title = :note.title, note_body = :note.body WHERE id = :id")
  int update(long id, NewNote note);

  @Delete("DELETE FROM notes WHERE id = :id")
  int deleteById(long id);
}
```
And at the HTTP boundary, routes map explicitly to dedicated `@Json` wire DTOs:
```java
@Json
public record NoteResponse(long id, String title, String body) {
  static NoteResponse from(NoteRow row) {
    return new NoteResponse(row.id(), row.title(), row.body());
  }
}
```
*   **Compile-Time Binding & Validation**:
    *   Rewrites `:name` and `:param.component` placeholders into static `?` SQL constants at compile time.
    *   Emits a `javac` error if a placeholder does not match any parameter or record component accessor.
    *   Uses `<Record>_RowMapper.INSTANCE` automatically for `@RowMapped` return types (`List<T>`, `Optional<T>`, `T`), plus scalar returns (`int`, `long`, `OptionalLong`, `boolean`, `String`).
*   **Transaction Participation**:
    *   Generated implementations delegate to `QueryOperations` (satisfied by both `Database` and `Transaction`) and expose a generated `with(Transaction tx)` helper (or `Transaction` parameter overload) so multi-step repository calls share a single transaction cleanly.

### 2. Zero-Coupling Persistence / API Boundary & SQL Projection Guardrails

#### A. Strict DB vs. API Record Separation (`@PersistenceMarker` vs. `@MediaMarker`)
*   **Shared meta-annotations in `kestrel-aot-core-api`**: Introduce `@PersistenceMarker` (`@Retention(RetentionPolicy.CLASS)`, `@Target(ElementType.ANNOTATION_TYPE)`) symmetrically alongside `@MediaMarker`, and meta-annotate `@RowMapped` and `@Table` with `@PersistenceMarker`.
*   **Core boundary validator (`BoundaryValidationAotExtension` in `kestrel-aot-core`)**: Emits a `javac` compile error if any type combines a `@PersistenceMarker` annotation with a `@MediaMarker` annotation. Runs in both AOT and Programmatic builds with zero knowledge of JSON or JDBC.
*   **JDBC signature & mapper checks (`kestrel-aot-features-jdbc`)**: Emits a `javac` compile error if any `@Repository` method parameter or return type (including unwrapped generic arguments such as `List<T>` / `Optional<T>`) or any `RowMapper<T>` declaration references a type annotated with a `@MediaMarker` annotation—zero dependency on `kestrel-aot-media-json` and zero hardcoded `@Json` references.

#### B. SQL Projection Hygiene (Anti-Over-Fetching)
*   **Compile-time `SELECT *` ban**: Any `@Query` containing top-level `SELECT *` or qualified `alias.*` fails compilation with a `javac` error instructing the developer to list explicit columns (`COUNT(*)` and arithmetic `(a * b)` remain allowed).
*   **Runtime `SELECT *` guard on `DatabaseConfig` (`kestrel-features-jdbc`)**: Enforces zero-reflection `SELECT *` rejection in `Database` / `Transaction` queries by default (`forbidSelectStar = true`), configurable via `DatabaseConfig.Builder#allowSelectStar()`, `forbidSelectStar(boolean)`, or `forbid-select-star` config key.
*   **Column-to-record alignment**: For statically parseable `SELECT <columns> FROM ...` queries returning `@RowMapped` records (`T`, `List<T>`, `Optional<T>`):
    *   Extract each projected column name or explicit `AS <alias>` (stripping table qualifiers like `n.title` $\rightarrow$ `title`).
    *   Require explicit `AS <alias>` for SQL expressions/functions (e.g., `COUNT(*) AS total`).
    *   Emit a `javac` error if any selected column does not match a component on the target `@RowMapped` record (preventing over-fetching) or if any record component's expected column (`@Column("...")` or record component name / snake_case equivalent) is missing from the `SELECT` list.

### 3. Optional Single-Table CRUD (`@Table` & `@Id`)
*   Annotating a `@RowMapped` record with `@Table("notes")` and `@Id(generated = true)` (or extending `CrudRepository<T, ID>` in `kestrel-features-jdbc`) generates static SQL CRUD methods (`findById`, `findAll`, `insert`, `update`, `deleteById`, `existsById`, `count`) using direct record component accessors and `<Record>_RowMapper.INSTANCE`.
*   Generated `SELECT` queries always emit explicit column lists derived from the record components (never `SELECT *`).
*   `@Table` records carry `@PersistenceMarker` and therefore cannot carry `@MediaMarker` (`@Json`).
*   No lazy loading, no dirty checking, no runtime proxies.

### 4. AOT DI & Testing Integration
*   `RepositoryAotExtension` implements `KestrelAotExtension`, generating `@Singleton` `*_Impl(Database)` classes (using the two-round `generateInitial()` + `BeanWiringExtension` pattern) so `BeanGraphPlanner` wires `NoteRepository` directly into controllers and `@KestrelAotTest` can override repositories with `@MockBean`.

## Implementation Plan
1.  Add `@PersistenceMarker` to `kestrel-aot-core-api` and `BoundaryValidationAotExtension` to `kestrel-aot-core`.
2.  Add `CrudRepository<T, ID>` and `SqlGuard` (`forbidSelectStar` default `true` on `DatabaseConfig`) to `kestrel-features-jdbc`.
3.  Add `@Repository`, `@Query`, `@Insert`, `@Update`, `@Delete`, `@Table` (`@PersistenceMarker`), and `@Id` to `kestrel-aot-features-jdbc-api`, and mark `@RowMapped` with `@PersistenceMarker`.
4.  Implement `@MediaMarker` signature/mapper boundary validation, SQL placeholder parser, `SELECT *` & column-to-record projection validator, and `RepositoryClassGenerator` + `CrudMethodGenerator` in `kestrel-aot-features-jdbc`.
5.  Refactor `NotesRoutes` / `Note` in `kestrel-aot-example` (and programmatic `NoteRoutes` in `kestrel-example`) into separated persistence and `@Json` API records, add compile-testing + H2 + `@KestrelAotTest` slice tests, and verify JDBC performance tests.
