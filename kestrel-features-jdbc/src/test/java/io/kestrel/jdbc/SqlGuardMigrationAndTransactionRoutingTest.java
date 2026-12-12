package io.kestrel.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class SqlGuardMigrationAndTransactionRoutingTest {

  @Test
  void sqlGuardRejectsCommentMultilineDistinctOnAndSetOperationSelectStars() {
    assertThatThrownBy(() -> SqlGuard.validateQuery("SELECT * /* c */ FROM items", true))
        .isInstanceOf(DatabaseException.class);
    assertThatThrownBy(() -> SqlGuard.validateQuery("SELECT DISTINCT\n* FROM items", true))
        .isInstanceOf(DatabaseException.class);
    assertThatThrownBy(() -> SqlGuard.validateQuery("SELECT ALL\n* FROM items", true))
        .isInstanceOf(DatabaseException.class);
    assertThatThrownBy(() -> SqlGuard.validateQuery("SELECT DISTINCT ON (id) * FROM items", true))
        .isInstanceOf(DatabaseException.class);
    assertThatThrownBy(() -> SqlGuard.validateQuery("SELECT id FROM a UNION SELECT * FROM b", true))
        .isInstanceOf(DatabaseException.class);
    assertThatThrownBy(
            () -> SqlGuard.validateQuery("SELECT id FROM a INTERSECT SELECT b.* FROM b", true))
        .isInstanceOf(DatabaseException.class);
    assertThatThrownBy(() -> SqlGuard.validateQuery("SELECT 1 UNION ALL SELECT * FROM t", true))
        .isInstanceOf(DatabaseException.class);

    assertThatCode(
            () ->
                SqlGuard.validateQuery("SELECT '/* */', id FROM a UNION SELECT name FROM b", true))
        .doesNotThrowAnyException();
  }

  @Test
  void singleConnectionPoolMigratesWithoutSelfDeadlock() {
    DatabaseConfig config =
        DatabaseConfig.builder("jdbc:h2:mem:p47_single_pool;DB_CLOSE_DELAY=-1")
            .username("sa")
            .password("")
            .maximumPoolSize(1)
            .migrations(
                DatabaseMigrations.builder()
                    .add(1, "init", "CREATE TABLE items (id INT PRIMARY KEY, name VARCHAR(64))")
                    .build())
            .build();
    try (Database db = Database.create(config)) {
      db.start();
      db.update("INSERT INTO items (id, name) VALUES (?, ?)", 1, "one");
      assertThat(db.queryOne("SELECT name FROM items WHERE id = ?", r -> r.getString("name"), 1))
          .hasValue("one");
    }
  }

  @Test
  void autoCommitFalseStandaloneWritesCommitAndWriterBypassesNestedReadOnly() {
    DatabaseConfig writerCfg =
        DatabaseConfig.builder("jdbc:h2:mem:p47_autocommit;DB_CLOSE_DELAY=-1")
            .username("sa")
            .password("")
            .autoCommit(false)
            .build();
    DatabaseConfig readerCfg =
        DatabaseConfig.builder("jdbc:h2:mem:p47_autocommit;DB_CLOSE_DELAY=-1")
            .username("sa")
            .password("")
            .build();

    try (Database db = Database.create(writerCfg, readerCfg)) {
      db.execute("CREATE TABLE notes (id INT AUTO_INCREMENT PRIMARY KEY, body VARCHAR(64))");
      long id = db.insertAndReturnKey("INSERT INTO notes (body) VALUES (?)", "first").orElseThrow();
      assertThat(id).isGreaterThan(0L);
      db.update("UPDATE notes SET body = ? WHERE id = ?", "updated", id);
      db.batchUpdate("INSERT INTO notes (body) VALUES (?)", List.<Object[]>of(new Object[] {"b1"}));
      assertThat(db.query("SELECT body FROM notes", r -> r.getString("body")))
          .containsExactlyInAnyOrder("updated", "b1");

      // Nested inTransactionReadOnly inside writable inTransaction keeps writer().query on outer tx
      db.inTransaction(
          tx -> {
            tx.update("INSERT INTO notes (body) VALUES (?)", "uncommitted");
            List<String> writerSeen =
                db.inTransactionReadOnly(
                    () -> db.writer().query("SELECT body FROM notes", r -> r.getString("body")));
            assertThat(writerSeen).contains("uncommitted");
            tx.setRollbackOnly();
            return null;
          });
      assertThat(db.query("SELECT body FROM notes", r -> r.getString("body")))
          .doesNotContain("uncommitted");

      // inNewTransaction commits independently of an outer transaction that rolls back
      db.inTransaction(
          outer -> {
            db.inNewTransaction(
                inner -> {
                  inner.update("INSERT INTO notes (body) VALUES (?)", "independent");
                  return null;
                });
            outer.setRollbackOnly();
            return null;
          });
      assertThat(db.query("SELECT body FROM notes", r -> r.getString("body")))
          .contains("independent");
    }
  }
}
