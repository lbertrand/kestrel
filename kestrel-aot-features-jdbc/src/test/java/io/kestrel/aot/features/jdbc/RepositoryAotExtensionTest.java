package io.kestrel.aot.features.jdbc;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.tools.JavaFileObject;

import io.kestrel.aot.core.KestrelAotProcessor;
import io.kestrel.jdbc.CrudRepository;
import io.kestrel.jdbc.Database;
import io.kestrel.jdbc.DatabaseConfig;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.Compiler;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RepositoryAotExtensionTest {

  @TempDir Path tempDir;

  @Test
  void generatesAndExecutesExplicitSqlAndCrudRepositoriesAgainstH2() throws Exception {
    JavaFileObject noteRow =
        JavaFileObjects.forSourceString(
            "com.example.NoteRow",
            """
            package com.example;

            import io.kestrel.aot.jdbc.Column;
            import io.kestrel.aot.jdbc.Id;
            import io.kestrel.aot.jdbc.RowMapped;
            import io.kestrel.aot.jdbc.Table;

            @RowMapped
            @Table("notes")
            public record NoteRow(@Id(generated = true) long id, String title, @Column("note_body") String body) {}
            """);
    JavaFileObject noteSummary =
        JavaFileObjects.forSourceString(
            "com.example.NoteSummary",
            """
            package com.example;

            import io.kestrel.aot.jdbc.RowMapped;

            @RowMapped
            public record NoteSummary(long id, String title) {}
            """);
    JavaFileObject newNote =
        JavaFileObjects.forSourceString(
            "com.example.NewNote",
            """
            package com.example;

            public record NewNote(String title, String body) {}
            """);
    JavaFileObject noteRepo =
        JavaFileObjects.forSourceString(
            "com.example.NoteRepo",
            """
            package com.example;

            import io.kestrel.aot.jdbc.Delete;
            import io.kestrel.aot.jdbc.Insert;
            import io.kestrel.aot.jdbc.Query;
            import io.kestrel.aot.jdbc.Repository;
            import io.kestrel.aot.jdbc.Update;
            import io.kestrel.jdbc.CrudRepository;
            import io.kestrel.jdbc.Transaction;
            import java.util.List;
            import java.util.Optional;
            import java.util.OptionalLong;

            @Repository
            public interface NoteRepo extends CrudRepository<NoteRow, Long> {

              @Query("SELECT id, title FROM notes ORDER BY id")
              List<NoteSummary> findSummaries();

              @Query("SELECT id, title, note_body FROM notes WHERE id = :id")
              NoteRow requireById(long id);

              @Query("SELECT COUNT(*) AS total FROM notes")
              long countNotes();

              @Query("SELECT title FROM notes WHERE id = :id")
              Optional<String> findTitle(long id);

              @Insert("INSERT INTO notes (title, note_body) VALUES (:title, :body)")
              long insertCommand(NewNote note);

              @Insert("INSERT INTO notes (title, note_body) VALUES (:note.title, :note.body)")
              OptionalLong insertOptionalKey(NewNote note, Transaction tx);

              @Update("UPDATE notes SET title = :note.title, note_body = :note.body WHERE id = :id")
              boolean updateNote(long id, NewNote note);

              @Delete("DELETE FROM notes WHERE id = :id")
              void removeNote(long id);

              NoteRepo with(Transaction tx);
            }
            """);
    JavaFileObject tokenRow =
        JavaFileObjects.forSourceString(
            "com.example.TokenRow",
            """
            package com.example;

            import io.kestrel.aot.jdbc.Id;
            import io.kestrel.aot.jdbc.RowMapped;
            import io.kestrel.aot.jdbc.Table;

            @RowMapped
            @Table("tokens")
            public record TokenRow(@Id(generated = false) String tokenKey, String owner) {}
            """);
    JavaFileObject tokenRepo =
        JavaFileObjects.forSourceString(
            "com.example.TokenRepo",
            """
            package com.example;

            import io.kestrel.aot.jdbc.Repository;
            import io.kestrel.jdbc.CrudRepository;

            @Repository
            public interface TokenRepo extends CrudRepository<TokenRow, String> {}
            """);

    JavaFileObject dbFactory =
        JavaFileObjects.forSourceString(
            "com.example.TestDbFactory",
            """
            package com.example;

            import io.kestrel.aot.annotations.Bean;
            import io.kestrel.aot.annotations.Factory;
            import io.kestrel.jdbc.Database;

            @Factory
            public class TestDbFactory {
              @Bean
              public Database database() {
                return null;
              }
            }
            """);

    Compilation compilation =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(dbFactory, noteRow, noteSummary, newNote, noteRepo, tokenRow, tokenRepo);

    assertThat(compilation).succeeded();
    for (JavaFileObject file : compilation.generatedFiles()) {
      if (file.getKind() == JavaFileObject.Kind.CLASS) {
        String rel = file.toUri().getPath().replaceFirst("^/CLASS_OUTPUT/", "");
        Path out = tempDir.resolve(rel);
        Files.createDirectories(out.getParent());
        try (var in = file.openInputStream()) {
          Files.write(out, in.readAllBytes());
        }
      }
    }

    try (URLClassLoader loader =
            new URLClassLoader(new URL[] {tempDir.toUri().toURL()}, getClass().getClassLoader());
        Database db =
            Database.create(
                DatabaseConfig.builder(
                        "jdbc:h2:mem:repo_aot_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1")
                    .build())) {
      db.execute(
          "CREATE TABLE notes (id IDENTITY PRIMARY KEY, title VARCHAR(100), note_body VARCHAR(255))");
      db.execute("CREATE TABLE tokens (token_key VARCHAR(64) PRIMARY KEY, owner VARCHAR(64))");

      Class<?> noteImplClass = Class.forName("com.example.NoteRepo_Impl", true, loader);
      @SuppressWarnings("unchecked")
      CrudRepository<Object, Long> crud =
          (CrudRepository<Object, Long>)
              noteImplClass.getConstructor(Database.class).newInstance(db);

      Class<?> newNoteClass = Class.forName("com.example.NewNote", true, loader);
      Object cmd = newNoteClass.getConstructor(String.class, String.class).newInstance("T1", "B1");
      Method insertCmd = noteImplClass.getMethod("insertCommand", newNoteClass);
      long id1 = (long) insertCmd.invoke(crud, cmd);
      assertThat(id1).isEqualTo(1L);

      Class<?> noteRowClass = Class.forName("com.example.NoteRow", true, loader);
      Object entity =
          noteRowClass
              .getConstructor(long.class, String.class, String.class)
              .newInstance(0L, "T2", "B2");
      Object inserted = crud.insert(entity);
      long id2 = (long) noteRowClass.getMethod("id").invoke(inserted);
      assertThat(id2).isEqualTo(2L);
      assertThat(crud.count()).isEqualTo(2L);
      assertThat(crud.existsById(id2)).isTrue();
      assertThat(crud.findAll()).hasSize(2);
      assertThat(crud.findById(id1)).isPresent();
      assertThat((long) noteImplClass.getMethod("countNotes").invoke(crud)).isEqualTo(2L);
      assertThat((List<?>) noteImplClass.getMethod("findSummaries").invoke(crud)).hasSize(2);
      @SuppressWarnings("unchecked")
      Optional<String> foundTitle =
          (Optional<String>) noteImplClass.getMethod("findTitle", long.class).invoke(crud, id1);
      assertThat(foundTitle).contains("T1");

      Object updatedEntity =
          noteRowClass
              .getConstructor(long.class, String.class, String.class)
              .newInstance(id2, "T2-upd", "B2-upd");
      assertThat(crud.update(updatedEntity)).isEqualTo(1);
      assertThat(
              (boolean)
                  noteImplClass
                      .getMethod("updateNote", long.class, newNoteClass)
                      .invoke(crud, id1, cmd))
          .isTrue();

      // Transaction rollback check via with(Transaction) + Transaction param
      db.inTransactionVoid(
          tx -> {
            try {
              Object txRepo =
                  noteImplClass
                      .getMethod("with", io.kestrel.jdbc.Transaction.class)
                      .invoke(crud, tx);
              noteImplClass
                  .getMethod("insertOptionalKey", newNoteClass, io.kestrel.jdbc.Transaction.class)
                  .invoke(txRepo, cmd, tx);
              tx.setRollbackOnly();
            } catch (Exception e) {
              throw new RuntimeException(e);
            }
          });
      assertThat(crud.count()).isEqualTo(2L);

      noteImplClass.getMethod("removeNote", long.class).invoke(crud, id1);
      assertThat(crud.deleteById(id2)).isEqualTo(1);
      assertThat(crud.count()).isZero();

      // Assigned (generated = false) ID CRUD test
      Class<?> tokenImplClass = Class.forName("com.example.TokenRepo_Impl", true, loader);
      @SuppressWarnings("unchecked")
      CrudRepository<Object, String> tokenCrud =
          (CrudRepository<Object, String>)
              tokenImplClass.getConstructor(Database.class).newInstance(db);
      Class<?> tokenRowClass = Class.forName("com.example.TokenRow", true, loader);
      Object tok =
          tokenRowClass.getConstructor(String.class, String.class).newInstance("k1", "alice");
      tokenCrud.insert(tok);
      assertThat(tokenCrud.findById("k1")).isPresent();
      assertThat(tokenCrud.deleteById("k1")).isEqualTo(1);
    }
  }

  @Test
  void rejectsMediaAnnotatedTypesInRowMappedTableRepositoryAndRowMapper() {
    JavaFileObject badCombined =
        JavaFileObjects.forSourceString(
            "com.example.BadCombined",
            """
            package com.example;

            import io.kestrel.aot.annotations.Text;
            import io.kestrel.aot.jdbc.Id;
            import io.kestrel.aot.jdbc.RowMapped;
            import io.kestrel.aot.jdbc.Table;

            @RowMapped
            @Table("bad")
            @Text
            public record BadCombined(@Id long id, String name) {}
            """);
    Compilation c1 =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(badCombined);
    assertThat(c1).failed();
    assertThat(c1).hadErrorContaining("cannot combine persistence annotation");

    JavaFileObject mediaDto =
        JavaFileObjects.forSourceString(
            "com.example.MediaDto",
            """
            package com.example;

            import io.kestrel.aot.annotations.Text;

            @Text
            public record MediaDto(long id, String name) {}
            """);
    JavaFileObject badRepo =
        JavaFileObjects.forSourceString(
            "com.example.BadRepo",
            """
            package com.example;

            import io.kestrel.aot.jdbc.Insert;
            import io.kestrel.aot.jdbc.Query;
            import io.kestrel.aot.jdbc.Repository;
            import java.util.List;

            @Repository
            public interface BadRepo {
              @Query("SELECT id, name FROM bad")
              List<MediaDto> findAll();

              @Insert("INSERT INTO bad (name) VALUES (:name)")
              long insert(MediaDto dto);
            }
            """);
    Compilation c2 =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(mediaDto, badRepo);
    assertThat(c2).failed();
    assertThat(c2).hadErrorContaining("cannot use @Text media type 'MediaDto'");

    JavaFileObject badMapperHolder =
        JavaFileObjects.forSourceString(
            "com.example.BadMapperHolder",
            """
            package com.example;

            import io.kestrel.jdbc.RowMapper;

            public class BadMapperHolder {
              private static final RowMapper<MediaDto> MAPPER = r -> new MediaDto(r.getLong("id"), r.getString("name"));
            }
            """);
    Compilation c3 =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(mediaDto, badMapperHolder);
    assertThat(c3).failed();
    assertThat(c3)
        .hadErrorContaining("RowMapper declaration cannot use @Text media type 'MediaDto'");
  }

  @Test
  void rejectsSelectStarOverFetchingMissingColumnsAndBadPlaceholders() {
    JavaFileObject itemRow =
        JavaFileObjects.forSourceString(
            "com.example.ItemRow",
            """
            package com.example;

            import io.kestrel.aot.jdbc.RowMapped;

            @RowMapped
            public record ItemRow(long id, String title) {}
            """);
    JavaFileObject selectStarRepo =
        JavaFileObjects.forSourceString(
            "com.example.SelectStarRepo",
            """
            package com.example;

            import io.kestrel.aot.jdbc.Query;
            import io.kestrel.aot.jdbc.Repository;
            import java.util.List;

            @Repository
            public interface SelectStarRepo {
              @Query("SELECT * FROM items")
              List<ItemRow> findAll();
            }
            """);
    Compilation star =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(itemRow, selectStarRepo);
    assertThat(star).failed();
    assertThat(star).hadErrorContaining("SELECT * is forbidden in @Query");

    JavaFileObject overFetchRepo =
        JavaFileObjects.forSourceString(
            "com.example.OverFetchRepo",
            """
            package com.example;

            import io.kestrel.aot.jdbc.Query;
            import io.kestrel.aot.jdbc.Repository;
            import java.util.List;

            @Repository
            public interface OverFetchRepo {
              @Query("SELECT id, title, secret_col FROM items")
              List<ItemRow> findAll();
            }
            """);
    Compilation over =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(itemRow, overFetchRepo);
    assertThat(over).failed();
    assertThat(over).hadErrorContaining("unmapped column(s) [secret_col]");

    JavaFileObject missingColRepo =
        JavaFileObjects.forSourceString(
            "com.example.MissingColRepo",
            """
            package com.example;

            import io.kestrel.aot.jdbc.Query;
            import io.kestrel.aot.jdbc.Repository;
            import java.util.List;

            @Repository
            public interface MissingColRepo {
              @Query("SELECT id FROM items")
              List<ItemRow> findAll();
            }
            """);
    Compilation missing =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(itemRow, missingColRepo);
    assertThat(missing).failed();
    assertThat(missing).hadErrorContaining("omits column(s) [title]");

    JavaFileObject badPlaceholderRepo =
        JavaFileObjects.forSourceString(
            "com.example.BadPlaceholderRepo",
            """
            package com.example;

            import io.kestrel.aot.jdbc.Query;
            import io.kestrel.aot.jdbc.Repository;
            import java.util.Optional;

            @Repository
            public interface BadPlaceholderRepo {
              @Query("SELECT id, title FROM items WHERE id = :missingId")
              Optional<ItemRow> findOne(long id);
            }
            """);
    Compilation badPh =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(itemRow, badPlaceholderRepo);
    assertThat(badPh).failed();
    assertThat(badPh).hadErrorContaining("Unknown SQL placeholder :missingId");
  }

  @Test
  void supportsRemainingScalarAndDmlReturnVariantsAndIntGeneratedId() throws Exception {
    JavaFileObject dbFactory =
        JavaFileObjects.forSourceString(
            "com.example.VariantsDbFactory",
            """
            package com.example;

            import io.kestrel.aot.annotations.Bean;
            import io.kestrel.aot.annotations.Factory;
            import io.kestrel.jdbc.Database;

            @Factory
            public class VariantsDbFactory {
              @Bean
              public Database database() {
                return null;
              }
            }
            """);
    JavaFileObject itemRow =
        JavaFileObjects.forSourceString(
            "com.example.IntItemRow",
            """
            package com.example;

            import io.kestrel.aot.jdbc.Id;
            import io.kestrel.aot.jdbc.RowMapped;
            import io.kestrel.aot.jdbc.Table;

            @RowMapped
            @Table("int_items")
            public record IntItemRow(@Id(generated = true) int id, String label) {}
            """);
    JavaFileObject repo =
        JavaFileObjects.forSourceString(
            "com.example.VariantsRepo",
            """
            package com.example;

            import io.kestrel.aot.jdbc.Delete;
            import io.kestrel.aot.jdbc.Insert;
            import io.kestrel.aot.jdbc.Query;
            import io.kestrel.aot.jdbc.Repository;
            import io.kestrel.aot.jdbc.Update;
            import io.kestrel.jdbc.CrudRepository;
            import java.util.Optional;
            import java.util.OptionalLong;

            @Repository
            public interface VariantsRepo extends CrudRepository<IntItemRow, Integer> {

              @Query("SELECT COUNT(*) AS cnt FROM int_items")
              int countInt();

              @Query("SELECT EXISTS(SELECT 1 FROM int_items) AS ok FROM int_items LIMIT 1")
              boolean hasAny();

              @Query("SELECT label FROM int_items WHERE id = :id")
              String getLabel(int id);

              @Query("SELECT id FROM int_items WHERE label = :label")
              OptionalLong findIdByLabel(String label);

              @Query("SELECT id FROM int_items WHERE label = :label")
              Optional<Long> findOptLong(String label);

              @Query("SELECT id FROM int_items WHERE label = :label")
              Optional<Integer> findOptInt(String label);

              @Query("SELECT id, label FROM int_items WHERE id = :id")
              Optional<IntItemRow> findRowOpt(int id);

              @Insert("INSERT INTO int_items (label) VALUES (:label)")
              int insertCount(String label);

              @Insert("INSERT INTO int_items (label) VALUES (:label)")
              void insertVoid(String label);

              @Update("UPDATE int_items SET label = :label WHERE id = :id")
              int rename(int id, String label);

              @Delete("DELETE FROM int_items WHERE id = :id")
              int removeCount(int id);

              @Delete("DELETE FROM int_items WHERE label = :label")
              void removeVoid(String label);

              default String helper() {
                return "ok";
              }

              static int staticHelper() {
                return 1;
              }
            }
            """);

    Compilation compilation =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(dbFactory, itemRow, repo);

    assertThat(compilation).succeeded();
  }

  @Test
  void rejectsInvalidTableIdCrudAndMethodSignatures() {
    assertCompilationFailsWith(
        """
        package com.example;
        import io.kestrel.aot.jdbc.Repository;
        @Repository
        public class TestUnit {}
        """,
        "@Repository can only be applied to interfaces");

    assertCompilationFailsWith(
        """
        package com.example;
        import io.kestrel.aot.jdbc.Id;
        import io.kestrel.aot.jdbc.RowMapped;
        import io.kestrel.aot.jdbc.Table;

        public class TestUnit {
          @Table("not_a_record")
          public static class NotARecord {}

          @Table("")
          public record BlankTable(String name) {}

          @RowMapped
          @Table("bad_id")
          public record BadGenId(@Id(generated = true) String id, String name) {}

          @RowMapped
          @Table("two_ids")
          public record TwoIds(@Id long a, @Id long b) {}

          public record OrphanId(@Id long id) {}
        }
        """,
        "@Table value must not be blank");

    assertCompilationFailsWith(
        """
        package com.example;
        import io.kestrel.aot.jdbc.RowMapped;
        import io.kestrel.aot.jdbc.Table;

        public class TestUnit {
          @RowMapped
          @Table("bad;table")
          public record InvalidTableName(long id, String name) {}
        }
        """,
        "not a valid SQL table name");

    assertCompilationFailsWith(
        """
        package com.example;
        import io.kestrel.aot.jdbc.Id;
        import io.kestrel.aot.jdbc.Repository;
        import io.kestrel.aot.jdbc.RowMapped;
        import io.kestrel.aot.jdbc.Table;
        import io.kestrel.jdbc.CrudRepository;

        public class TestUnit {
          @RowMapped
          public record NotATable(long id, String name) {}

          @RowMapped
          @Table("only_id")
          public record OnlyId(@Id long id) {}

          @RowMapped
          @Table("no_id")
          public record NoId(long id, String name) {}

          @RowMapped
          @Table("good_tbl")
          public record GoodTbl(@Id long id, String name) {}

          @Repository public interface RawCrud extends CrudRepository {}
          @Repository public interface NonTableCrud extends CrudRepository<NotATable, Long> {}
          @Repository public interface OnlyIdCrud extends CrudRepository<OnlyId, Long> {}
          @Repository public interface NoIdCrud extends CrudRepository<NoId, Long> {}
          @Repository public interface WrongIdCrud extends CrudRepository<GoodTbl, String> {}
        }
        """,
        "CrudRepository");

    assertCompilationFailsWith(
        """
        package com.example;
        import io.kestrel.aot.annotations.Text;
        import io.kestrel.aot.jdbc.Delete;
        import io.kestrel.aot.jdbc.Insert;
        import io.kestrel.aot.jdbc.Query;
        import io.kestrel.aot.jdbc.Repository;
        import io.kestrel.aot.jdbc.RowMapped;
        import io.kestrel.aot.jdbc.Update;
        import io.kestrel.jdbc.RowMapper;
        import io.kestrel.jdbc.Transaction;
        import java.util.List;
        import java.util.Map;

        public class TestUnit {
          @Text
          public record ApiDto(long id) {}

          @RowMapped
          public record RowA(long id, String title) {}

          public record Rec1(String title) {}
          public record Rec2(String title) {}

          public static class BadMapperMethods {
            RowMapper<ApiDto> returnBad() { return null; }
            void paramBad(RowMapper<ApiDto> m) {}
          }

          @Repository
          public interface BadMethodsRepo {
            void missingVerb();
            @Query("SELECT id FROM items") @Delete("DELETE FROM items") void twoVerbs();
            @Query("") long blankSql();
            @Query("SELECT id, title FROM items WHERE id = :id")
            List<RowA> twoTx(Transaction a, Transaction b);
            @Query("SELECT id, title FROM items WHERE title = :missing.field")
            List<RowA> unknownRootWithField();
            @Query("SELECT id, title FROM items WHERE id = :id.")
            List<RowA> malformedPh(long id);
            @Query("SELECT id FROM items")
            List<String> listNonRowMapped();
            @Query("SELECT id, title FROM items WHERE title = :r.missing")
            List<RowA> unknownField(Rec1 r);
            @Query("SELECT id, title FROM items WHERE title = :s.missing")
            List<RowA> fieldOnNonRecord(String s);
            @Query("SELECT id, title FROM items WHERE title = :title")
            List<RowA> ambiguousPlaceholder(Rec1 a, Rec2 b);
            @Query("SELECT id, UPPER(title) FROM items")
            List<RowA> unaliasedExpr();
            @Query("SELECT COUNT(*) FROM items")
            long scalarNoAlias();
            @Query("SELECT id FROM items")
            Map<String, Object> badQueryReturn();
            @Insert("INSERT INTO items (title) VALUES (:t)")
            String badInsertReturn(String t);
            @Update("UPDATE items SET title = :t")
            String badUpdateReturn(String t);
            @Insert("INSERT INTO items (id) VALUES (:dtos)")
            void badArrayMedia(ApiDto[] dtos);
          }
        }
        """,
        "");
  }

  private void assertCompilationFailsWith(String source, String expectedError) {
    Compilation compilation =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(JavaFileObjects.forSourceString("com.example.TestUnit", source));
    assertThat(compilation).failed();
    if (!expectedError.isEmpty()) {
      assertThat(compilation).hadErrorContaining(expectedError);
    }
  }
}
