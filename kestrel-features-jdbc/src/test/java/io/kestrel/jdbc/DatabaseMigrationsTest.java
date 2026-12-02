package io.kestrel.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class DatabaseMigrationsTest {

  private static String uniqueH2Url() {
    return "jdbc:h2:mem:mig_"
        + UUID.randomUUID().toString().replace("-", "")
        + ";DB_CLOSE_DELAY=-1";
  }

  @Test
  void appliesMultiStatementAndClasspathMigrationsIdempotently() {
    try (Database db = Database.create(DatabaseConfig.builder(uniqueH2Url()).build())) {
      DatabaseMigrations initial =
          DatabaseMigrations.builder()
              .addClasspath(1, "create items", "migrations/V1__create_items.sql")
              .build();

      MigrationResult firstRun = initial.migrate(db);
      assertThat(firstRun.appliedCount()).isEqualTo(1);
      assertThat(firstRun.alreadyAppliedCount()).isZero();
      assertThat(firstRun.currentVersion()).isEqualTo(1);
      assertThat(firstRun.applied()).hasSize(1);
      assertThat(firstRun.applied().getFirst().version()).isEqualTo(1);
      assertThat(firstRun.applied().getFirst().description()).isEqualTo("create items");
      assertThat(firstRun.applied().getFirst().executionTime()).isNotNull();

      String seeded =
          db.queryOne(
                  "SELECT label FROM items WHERE id = ?",
                  row -> java.util.Objects.requireNonNull(row.getString("label")),
                  1L)
              .orElseThrow();
      assertThat(seeded).isEqualTo("alpha;beta");

      MigrationResult secondRun = initial.migrate(db);
      assertThat(secondRun.appliedCount()).isZero();
      assertThat(secondRun.alreadyAppliedCount()).isEqualTo(1);
      assertThat(secondRun.currentVersion()).isEqualTo(1);
      assertThat(secondRun.applied()).isEmpty();

      DatabaseMigrations upgraded =
          DatabaseMigrations.builder()
              .add(Migration.fromClasspath(1, "create items", "/migrations/V1__create_items.sql"))
              .add(2, "add note column", "ALTER TABLE items ADD COLUMN note VARCHAR(100);")
              .build();
      assertThat(upgraded.migrations()).extracting(Migration::version).containsExactly(1, 2);
      assertThat(upgraded.tableName()).isEqualTo(DatabaseMigrations.DEFAULT_TABLE_NAME);
      assertThat(upgraded.baselineOnEmpty()).isFalse();

      MigrationResult thirdRun = upgraded.migrate(db);
      assertThat(thirdRun.appliedCount()).isEqualTo(1);
      assertThat(thirdRun.alreadyAppliedCount()).isEqualTo(1);
      assertThat(thirdRun.currentVersion()).isEqualTo(2);
    }
  }

  @Test
  void failsOnChecksumMismatchAndOutOfOrderMigration() {
    try (Database db = Database.create(DatabaseConfig.builder(uniqueH2Url()).build())) {
      DatabaseMigrations.of(
              Migration.of(1, "init", "CREATE TABLE t1 (id INT PRIMARY KEY);"),
              Migration.of(2, "second", "CREATE TABLE t2 (id INT PRIMARY KEY);"))
          .migrate(db);

      DatabaseMigrations modified =
          DatabaseMigrations.of(
              Migration.of(1, "init", "CREATE TABLE t1 (id BIGINT PRIMARY KEY);"),
              Migration.of(2, "second", "CREATE TABLE t2 (id INT PRIMARY KEY);"));
      assertThatThrownBy(() -> modified.migrate(db))
          .isInstanceOf(MigrationException.class)
          .hasMessageContaining("Checksum mismatch")
          .hasMessageContaining("V1");

      DatabaseMigrations skippedV3 =
          DatabaseMigrations.builder()
              .add(1, "init", "CREATE TABLE t1 (id INT PRIMARY KEY);")
              .add(2, "second", "CREATE TABLE t2 (id INT PRIMARY KEY);")
              .add(4, "fourth", "CREATE TABLE t4 (id INT PRIMARY KEY);")
              .build();
      skippedV3.migrate(db);

      DatabaseMigrations outOfOrderV3 =
          DatabaseMigrations.builder()
              .add(1, "init", "CREATE TABLE t1 (id INT PRIMARY KEY);")
              .add(2, "second", "CREATE TABLE t2 (id INT PRIMARY KEY);")
              .add(3, "late", "CREATE TABLE t3_late (id INT PRIMARY KEY);")
              .add(4, "fourth", "CREATE TABLE t4 (id INT PRIMARY KEY);")
              .build();
      assertThatThrownBy(() -> outOfOrderV3.migrate(db))
          .isInstanceOf(MigrationException.class)
          .hasMessageContaining("Out-of-order migration V3");
    }
  }

  @Test
  void rollsBackFailingMigrationAndLeavesHistoryUntouched() {
    try (Database db = Database.create(DatabaseConfig.builder(uniqueH2Url()).build())) {
      db.execute("CREATE TABLE audit_log (id INT PRIMARY KEY, msg VARCHAR(50))");

      DatabaseMigrations failing =
          DatabaseMigrations.of(
              Migration.of(
                  1,
                  "bad step",
                  """
                  INSERT INTO audit_log (id, msg) VALUES (1, 'step1');
                  INSERT INTO non_existent_table (id) VALUES (99);
                  """));

      assertThatThrownBy(() -> failing.migrate(db))
          .isInstanceOf(MigrationException.class)
          .hasMessageContaining("Failed to apply migration V1");

      long auditCount =
          db.queryOne("SELECT COUNT(id) AS c FROM audit_log", r -> r.getLong("c")).orElseThrow();
      long historyCount =
          db.queryOne(
                  "SELECT COUNT(version) AS c FROM " + DatabaseMigrations.DEFAULT_TABLE_NAME,
                  r -> r.getLong("c"))
              .orElseThrow();
      assertThat(auditCount).isZero();
      assertThat(historyCount).isZero();
    }
  }

  @Test
  void baselineOnEmptyRecordsVersionsWithoutExecutingSql() {
    try (Database db = Database.create(DatabaseConfig.builder(uniqueH2Url()).build())) {
      db.execute("CREATE TABLE existing_tbl (id INT PRIMARY KEY)");

      DatabaseMigrations baseline =
          DatabaseMigrations.builder()
              .tableName("custom_schema_history")
              .baselineOnEmpty(true)
              .add(1, "existing", "CREATE TABLE existing_tbl (id INT PRIMARY KEY);")
              .build();
      assertThat(baseline.tableName()).isEqualTo("custom_schema_history");
      assertThat(baseline.baselineOnEmpty()).isTrue();

      MigrationResult baselineResult = baseline.migrate(db);
      assertThat(baselineResult.appliedCount()).isZero();
      assertThat(baselineResult.alreadyAppliedCount()).isEqualTo(1);
      assertThat(baselineResult.currentVersion()).isEqualTo(1);

      DatabaseMigrations next =
          DatabaseMigrations.builder()
              .tableName("custom_schema_history")
              .baselineOnEmpty(true)
              .add(1, "existing", "CREATE TABLE existing_tbl (id INT PRIMARY KEY);")
              .add(2, "add col", "ALTER TABLE existing_tbl ADD COLUMN label VARCHAR(50);")
              .build();

      MigrationResult upgradeResult = next.migrate(db);
      assertThat(upgradeResult.appliedCount()).isEqualTo(1);
      assertThat(upgradeResult.alreadyAppliedCount()).isEqualTo(1);
      assertThat(upgradeResult.currentVersion()).isEqualTo(2);
    }
  }

  @Test
  void databaseStartRunsConfiguredMigrationsAndSupportsWriterReaderPools() {
    DatabaseMigrations migrations =
        DatabaseMigrations.of(
            Migration.of(
                1, "create books", "CREATE TABLE books (id INT PRIMARY KEY, title VARCHAR(100));"));
    String url = uniqueH2Url();
    DatabaseConfig config = DatabaseConfig.builder(url).migrations(migrations).build();
    assertThat(config.migrations()).isSameAs(migrations);

    try (Database db = Database.create(config)) {
      db.start();
      db.update("INSERT INTO books (id, title) VALUES (?, ?)", 1, "Kestrel");
      String title =
          db.queryOne(
                  "SELECT title FROM books WHERE id = ?",
                  r -> java.util.Objects.requireNonNull(r.getString("title")),
                  1)
              .orElseThrow();
      assertThat(title).isEqualTo("Kestrel");
    }

    // Dual writer/reader pool compatibility
    String dualUrl = uniqueH2Url();
    DatabaseConfig writerCfg = DatabaseConfig.builder(dualUrl).poolName("w").build();
    DatabaseConfig readerCfg = DatabaseConfig.builder(dualUrl).poolName("r").build();
    try (Database dualDb = Database.create(writerCfg, readerCfg)) {
      MigrationResult res =
          DatabaseMigrations.of(
                  Migration.of(1, "create writers", "CREATE TABLE writers (id INT PRIMARY KEY);"))
              .migrate(dualDb);
      assertThat(res.appliedCount()).isEqualTo(1);
      assertThat(res.currentVersion()).isEqualTo(1);
    }
  }

  @Test
  void validatesInputsAndSplitsComplexSqlScripts() {
    assertThat(Migration.checksum("SELECT 1;\r\nSELECT 2;\r"))
        .isEqualTo(Migration.checksum("SELECT 1;\nSELECT 2;\n"));

    List<String> split =
        SqlScriptSplitter.split(
            """
            -- leading comment
            CREATE TABLE "weird;name" (id INT PRIMARY KEY, txt VARCHAR(50));
            /* block; comment */
            INSERT INTO "weird;name" VALUES (1, 'a;''b;c');
            DO $$ BEGIN PERFORM 1; END $$;
            -- trailing comment only
            """);
    assertThat(split).hasSize(3);
    assertThat(split.get(1)).contains("'a;''b;c'");
    assertThat(split.get(2)).contains("DO $$ BEGIN PERFORM 1; END $$");

    assertThat(SqlScriptSplitter.split("-- comment only\n/* block */")).isEmpty();

    assertThatThrownBy(() -> Migration.of(0, "zero", "SELECT 1;"))
        .isInstanceOf(MigrationException.class);
    assertThatThrownBy(() -> Migration.of(1, "  ", "SELECT 1;"))
        .isInstanceOf(MigrationException.class);
    assertThatThrownBy(() -> Migration.of(1, "blank", "   "))
        .isInstanceOf(MigrationException.class);
    assertThatThrownBy(() -> Migration.of(1, "comments only", "-- only comment\n/* block */"))
        .isInstanceOf(MigrationException.class);
    assertThatThrownBy(() -> new Migration(1, "no checksum", "SELECT 1;", " "))
        .isInstanceOf(MigrationException.class);
    assertThatThrownBy(() -> Migration.fromClasspath(1, "missing", "migrations/does_not_exist.sql"))
        .isInstanceOf(MigrationException.class);
    assertThatThrownBy(() -> Migration.fromClasspath(1, "blank path", " "))
        .isInstanceOf(MigrationException.class);

    assertThatThrownBy(
            () ->
                DatabaseMigrations.builder()
                    .add(1, "first", "SELECT 1;")
                    .add(1, "dup", "SELECT 2;"))
        .isInstanceOf(MigrationException.class)
        .hasMessageContaining("Duplicate migration version");

    assertThatThrownBy(() -> DatabaseMigrations.builder().tableName(" "))
        .isInstanceOf(MigrationException.class);
    assertThatThrownBy(() -> DatabaseMigrations.builder().tableName("bad table; DROP"))
        .isInstanceOf(MigrationException.class);
    assertThat(DatabaseMigrations.builder().tableName("public.schema_history").build().tableName())
        .isEqualTo("public.schema_history");
  }

  @Test
  void splitsNamedDollarTagsUnterminatedTokensAndTrailingStatements() {
    assertThat(SqlScriptSplitter.split("SELECT 1")).containsExactly("SELECT 1");
    assertThat(SqlScriptSplitter.split("  ; \n\t ; SELECT 1 ;  ; ")).containsExactly("SELECT 1");
    assertThat(
            SqlScriptSplitter.split(
                "DO $fn$ BEGIN PERFORM 'a;b'; END $fn$; SELECT $1 + $a; SELECT $tag_1$x;y$tag_1$"))
        .containsExactly(
            "DO $fn$ BEGIN PERFORM 'a;b'; END $fn$", "SELECT $1 + $a", "SELECT $tag_1$x;y$tag_1$");
    assertThat(SqlScriptSplitter.split("SELECT 'unterminated"))
        .containsExactly("SELECT 'unterminated");
    assertThat(SqlScriptSplitter.split("SELECT /* unterminated"))
        .containsExactly("SELECT /* unterminated");
    assertThat(SqlScriptSplitter.split("SELECT $$unterminated"))
        .containsExactly("SELECT $$unterminated");
    assertThat(SqlScriptSplitter.split("SELECT $unclosed_tag"))
        .containsExactly("SELECT $unclosed_tag");
  }
}
