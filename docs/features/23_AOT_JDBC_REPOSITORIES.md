# Feature: AOT JDBC Repositories & Record Binding

## Vision
Bring the same compile-time ergonomics as `@Json` to relational database access: bind Java `record` types both **from** and **to** SQL with zero runtime reflection, zero dynamic proxies, and zero ORM session magic—offering both explicit SQL `@Repository` interfaces and optional single-table `@Table` / `@Id` CRUD.

## Technical Rationale
Phase 9 (`Database` + `@RowMapped`) already handles DB $\rightarrow$ `record` mapping without reflection, but developers still hand-write positional `?` parameters, manual record component unpacking (`note.title(), note.body()`), and `*_RowMapper.INSTANCE` boilerplate on every query. Generating concrete `*_Impl` repository classes at compile time validates `:named` / `:param.field` SQL placeholders against method parameters during `javac`, emits direct `Database` / `QueryOperations` calls, and preserves 100% transparency.

## Specification

### 1. Explicit SQL Repositories (`@Repository`)
Extend `kestrel-aot-features-jdbc-api` with `@Repository`, `@Query(String value)`, `@Insert(String value)`, `@Update(String value)`, `@Delete(String value)`:
```java
@Repository
public interface NoteRepository {

  @Query("SELECT id, title, note_body FROM notes ORDER BY id")
  List<Note> findAll();

  @Query("SELECT id, title, note_body FROM notes WHERE id = :id")
  Optional<Note> findById(long id);

  @Insert("INSERT INTO notes (title, note_body) VALUES (:title, :body)")
  long insert(CreateNoteRequest note);

  @Update("UPDATE notes SET title = :note.title, note_body = :note.body WHERE id = :id")
  int update(long id, CreateNoteRequest note);

  @Delete("DELETE FROM notes WHERE id = :id")
  int deleteById(long id);
}
```
*   **Compile-Time Binding & Validation**:
    *   Rewrites `:name` and `:param.component` placeholders into static `?` SQL constants at compile time.
    *   Emits a `javac` error if a placeholder does not match any parameter or record component accessor.
    *   Uses `<Record>_RowMapper.INSTANCE` automatically for `@RowMapped` return types (`List<T>`, `Optional<T>`, `T`), plus scalar returns (`int`, `long`, `OptionalLong`, `boolean`, `String`).
*   **Transaction Participation**:
    *   Generated implementations delegate to `QueryOperations` (satisfied by both `Database` and `Transaction`) and expose a generated `with(Transaction tx)` helper (or `Transaction` parameter overload) so multi-step repository calls share a single transaction cleanly.

### 2. Optional Single-Table CRUD (`@Table` & `@Id`)
*   Annotating a `@RowMapped` record with `@Table("notes")` and `@Id(generated = true)` (or extending a marker `CrudRepository<T, ID>`) generates static SQL CRUD methods (`findById`, `findAll`, `insert`, `update`, `deleteById`, `existsById`, `count`) using direct record component accessors and `<Record>_RowMapper.INSTANCE`.
*   No lazy loading, no dirty checking, no runtime proxies.

### 3. AOT DI & Testing Integration
*   `RepositoryAotExtension` implements `KestrelAotExtension`, registering generated `*_Impl(Database)` beans with `BeanGraphPlanner` so controllers inject `NoteRepository` directly and `@KestrelAotTest` can override repositories with `@MockBean`.

## Implementation Plan
1.  Add `@Repository`, `@Query`, `@Insert`, `@Update`, `@Delete`, `@Table`, `@Id`, and `CrudRepository<T, ID>` to `kestrel-aot-features-jdbc-api` / `kestrel-features-jdbc`.
2.  Implement SQL placeholder parser, validator, and `RepositoryClassGenerator` + `CrudClassGenerator` in `kestrel-aot-features-jdbc`.
3.  Update `NotesRoutes` in `kestrel-aot-example` to use `NoteRepository` and add compile-testing + H2 integration tests.
