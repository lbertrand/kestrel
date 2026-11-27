package io.kestrel.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class JdbcMutationEdgeCasesTest {

  @SuppressWarnings("try")
  @Test
  void coversPrimitiveGettersOptionalRowsTransactionsAndConfigBoundaries() {
    String url = "jdbc:h2:mem:jdbc_edges_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1";
    DatabaseConfig cfg =
        DatabaseConfig.builder(url)
            .poolName("edges-pool")
            .minimumIdle(0)
            .maximumPoolSize(4)
            .build();
    assertThat(cfg.poolName()).isEqualTo("edges-pool");
    assertThat(cfg.toHikariConfig().getMinimumIdle()).isZero();

    try (Database db = Database.create(cfg)) {
      db.execute(
          "CREATE TABLE metrics (id BIGINT PRIMARY KEY, score DOUBLE, ratio FLOAT, rank SMALLINT,"
              + " active BOOLEAN, note VARCHAR(32), qty INT)");
      db.inTransactionVoid(
          tx -> {
            tx.update(
                "INSERT INTO metrics (id, score, ratio, rank, active, note, qty) VALUES"
                    + " (1, 12.5, 0.75, 3, true, 'ok', 9)");
            tx.update(
                "INSERT INTO metrics (id, score, ratio, rank, active, note, qty) VALUES"
                    + " (2, 0.0, 0.0, 0, false, NULL, NULL)");
          });

      assertThat(db.isHealthy()).isTrue();
      assertThat(
              db.queryOne(
                  "SELECT id, score, ratio, rank, active, note, qty FROM metrics WHERE id = ?",
                  row ->
                      row.getLong("id")
                          + ":"
                          + row.getDouble("score")
                          + ":"
                          + row.getFloat("ratio")
                          + ":"
                          + row.getShort("rank")
                          + ":"
                          + row.getBoolean("active")
                          + ":"
                          + row.isNull("note")
                          + ":"
                          + row.getOptionalString("note").orElse("none")
                          + ":"
                          + row.getOptionalInt("qty").orElse(-1)
                          + ":"
                          + row.getOptionalFloat("ratio").orElse(-1f)
                          + ":"
                          + row.getOptionalBoolean("active").orElse(false),
                  1L))
          .contains("1:12.5:0.75:3:true:false:ok:9:0.75:true");

      assertThat(
              db.queryOne(
                  "SELECT active, note, qty FROM metrics WHERE id = ?",
                  row ->
                      !row.getBoolean("active")
                          && row.getOptionalString("note").isEmpty()
                          && row.getOptionalInt("qty").isEmpty(),
                  2L))
          .contains(true);

      String txResult =
          db.inTransaction(
              tx -> {
                int updated = tx.update("UPDATE metrics SET qty = ? WHERE id = ?", 42, 1L);
                var rows =
                    tx.query("SELECT id FROM metrics WHERE id = ?", r -> r.getLong("id"), 1L);
                assertThatThrownBy(() -> tx.query("SELECT * FROM metrics", r -> r.getLong("id")))
                    .isInstanceOf(DatabaseException.class);
                return updated + ":" + rows.size();
              });
      assertThat(txResult).isEqualTo("1:1");

      assertThatThrownBy(
              () ->
                  db.inTransactionVoid(
                      tx -> {
                        tx.update("UPDATE metrics SET qty = ? WHERE id = ?", 99, 1L);
                        throw new IllegalStateException("rollback-void");
                      }))
          .isInstanceOf(IllegalStateException.class);
      assertThat(db.queryOne("SELECT qty FROM metrics WHERE id = ?", r -> r.getInt("qty"), 1L))
          .contains(42);
      assertThatThrownBy(() -> db.queryOne("SELECT * FROM metrics", r -> r.getLong("id")))
          .isInstanceOf(DatabaseException.class);

      assertThatThrownBy(() -> db.queryOne("SELECT id FROM missing_tbl", r -> r.getLong("id")))
          .isInstanceOf(DatabaseException.class)
          .satisfies(ex -> assertThat(((DatabaseException) ex).errorCode()).isNotZero());

      db.close();
      db.close();
      assertThat(db.isHealthy()).isFalse();
    }
  }
}
