package io.kestrel.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import io.kestrel.Config;
import io.kestrel.observability.HealthResult;
import io.kestrel.observability.HealthStatus;

import org.junit.jupiter.api.Test;

class DatabasePoolAndAmbientTransactionTest {

  private static final RowMapper<String> NAME_MAPPER =
      row -> Objects.requireNonNull(row.getString("name"));

  @Test
  void routesReadsToReaderPoolAndWritesToPrimaryWithWriterEscapeHatch() {
    DatabaseConfig writerCfg =
        DatabaseConfig.builder("jdbc:h2:mem:p33_writer_1;DB_CLOSE_DELAY=-1")
            .poolName("p33-writer")
            .build();
    DatabaseConfig readerCfg =
        DatabaseConfig.builder("jdbc:h2:mem:p33_reader_1;DB_CLOSE_DELAY=-1")
            .poolName("p33-reader")
            .build();

    try (Database db = Database.create(writerCfg, readerCfg)) {
      db.execute("CREATE TABLE items (id IDENTITY PRIMARY KEY, name VARCHAR(64) NOT NULL)");
      db.insertAndReturnKey("INSERT INTO items (name) VALUES (?)", "from-writer");

      // Initialize separate reader DB with different row to prove routing
      try (Database readerDirect = Database.create(readerCfg)) {
        readerDirect.execute(
            "CREATE TABLE items (id IDENTITY PRIMARY KEY, name VARCHAR(64) NOT NULL)");
        readerDirect.update("INSERT INTO items (name) VALUES (?)", "from-reader");
      }

      assertThat(db.hasReaderPool()).isTrue();
      assertThat(db.readerStats()).isPresent();
      assertThat(db.isHealthy()).isTrue();
      assertThat(db.query("SELECT name FROM items", NAME_MAPPER)).containsExactly("from-reader");
      assertThat(db.queryOne("SELECT name FROM items", NAME_MAPPER)).contains("from-reader");

      // Escape hatch reads from primary writer pool
      assertThat(db.writer().query("SELECT name FROM items", NAME_MAPPER))
          .containsExactly("from-writer");
      assertThat(db.writer().queryOne("SELECT name FROM items", NAME_MAPPER))
          .contains("from-writer");

      // Reads inside an ambient write transaction stay on primary writer connection
      List<String> insideTx =
          db.inTransaction(() -> db.query("SELECT name FROM items", NAME_MAPPER));
      assertThat(insideTx).containsExactly("from-writer");

      HealthResult health = DatabaseHealthCheck.of(db).check();
      assertThat(health.status()).isEqualTo(HealthStatus.UP);
      assertThat(health.details()).containsKey("readerTotalConnections");
    }
  }

  @Test
  void buildsDualPoolsFromConfigAndHandlesInvalidReaderUrl() {
    Config cfg =
        Config.fromMap(
            Map.of(
                "db.url", "jdbc:h2:mem:p33_cfg_w;DB_CLOSE_DELAY=-1",
                "db.username", "sa",
                "db.password", "",
                "db.pool-name", "cfg-primary",
                "db.reader.url", "jdbc:h2:mem:p33_cfg_r;DB_CLOSE_DELAY=-1",
                "db.reader.max-pool-size", "4"));

    try (Database db = Database.fromConfig(cfg, "db")) {
      db.start();
      assertThat(db.hasReaderPool()).isTrue();
      assertThat(db.isHealthy()).isTrue();
      assertThat(db.readerStats()).isPresent();
      assertThat(db.stats().totalConnections()).isGreaterThanOrEqualTo(0);
    }

    assertThatThrownBy(
            () ->
                Database.create(
                    DatabaseConfig.builder("jdbc:h2:mem:p33_ok;DB_CLOSE_DELAY=-1").build(),
                    DatabaseConfig.builder("jdbc:invalid:driver://nowhere").build()))
        .isInstanceOf(RuntimeException.class);
  }

  @Test
  void scopedValueAmbientTransactionsCommitRollbackAndNestAcrossDatabases() {
    Database db1 =
        Database.create(
            DatabaseConfig.builder("jdbc:h2:mem:p33_tx_1;DB_CLOSE_DELAY=-1")
                .poolName("tx1")
                .build());
    Database db2 =
        Database.create(
            DatabaseConfig.builder("jdbc:h2:mem:p33_tx_2;DB_CLOSE_DELAY=-1")
                .poolName("tx2")
                .build());
    try (db1;
        db2) {
      db1.execute("CREATE TABLE logs (id IDENTITY PRIMARY KEY, name VARCHAR(64) NOT NULL)");
      db2.execute("CREATE TABLE logs (id IDENTITY PRIMARY KEY, name VARCHAR(64) NOT NULL)");

      // Ambient void + nested join + batch/update
      db1.inTransactionVoid(
          () -> {
            db1.insertAndReturnKey("INSERT INTO logs (name) VALUES (?)", "outer");
            db1.inTransactionVoid(
                () ->
                    db1.batchUpdate(
                        "INSERT INTO logs (name) VALUES (?)",
                        List.<Object[]>of(new Object[] {"inner"})));
            assertThat(db1.writer().query("SELECT name FROM logs ORDER BY id", NAME_MAPPER))
                .containsExactly("outer", "inner");
          });
      assertThat(db1.query("SELECT name FROM logs ORDER BY id", NAME_MAPPER))
          .containsExactly("outer", "inner");

      // Rollback on RuntimeException
      assertThatThrownBy(
              () ->
                  db1.inTransaction(
                      () -> {
                        db1.update("INSERT INTO logs (name) VALUES (?)", "rolled-back");
                        throw new IllegalStateException("abort");
                      }))
          .isInstanceOf(IllegalStateException.class);
      assertThat(db1.query("SELECT name FROM logs ORDER BY id", NAME_MAPPER))
          .containsExactly("outer", "inner");

      // Nested transactions across two distinct Database instances
      db1.inTransactionVoid(
          () -> {
            db1.update("INSERT INTO logs (name) VALUES (?)", "db1-cross");
            db2.inTransactionVoid(
                () -> db2.update("INSERT INTO logs (name) VALUES (?)", "db2-cross"));
          });
      assertThat(db1.query("SELECT name FROM logs ORDER BY id", NAME_MAPPER)).contains("db1-cross");
      assertThat(db2.query("SELECT name FROM logs ORDER BY id", NAME_MAPPER)).contains("db2-cross");
    }
  }

  @Test
  void readOnlyTransactionsEnforceReadOnlyAndSupportReaderPool() {
    DatabaseConfig writerCfg =
        DatabaseConfig.builder("jdbc:h2:mem:p33_ro_w;DB_CLOSE_DELAY=-1").build();
    DatabaseConfig readerCfg =
        DatabaseConfig.builder("jdbc:h2:mem:p33_ro_r;DB_CLOSE_DELAY=-1").build();

    try (Database db = Database.create(writerCfg, readerCfg)) {
      db.execute("CREATE TABLE notes (id IDENTITY PRIMARY KEY, name VARCHAR(64) NOT NULL)");
      db.update("INSERT INTO notes (name) VALUES (?)", "writer-note");

      try (Database readerInit = Database.create(readerCfg)) {
        readerInit.execute(
            "CREATE TABLE notes (id IDENTITY PRIMARY KEY, name VARCHAR(64) NOT NULL)");
        readerInit.update("INSERT INTO notes (name) VALUES (?)", "reader-note");
      }

      assertThat(db.inTransactionReadOnly(() -> db.query("SELECT name FROM notes", NAME_MAPPER)))
          .containsExactly("reader-note");
      Optional<String> found =
          db.inTransactionReadOnly(tx -> tx.queryOne("SELECT name FROM notes", NAME_MAPPER));
      assertThat(found).contains("reader-note");

      db.inTransactionReadOnlyVoid(
          () ->
              assertThatThrownBy(() -> db.update("INSERT INTO notes (name) VALUES (?)", "nope"))
                  .isInstanceOf(DatabaseException.class)
                  .hasMessageContaining("read-only"));

      db.inTransactionReadOnlyVoid(
          tx ->
              assertThatThrownBy(() -> db.inTransaction(() -> "illegal-write"))
                  .isInstanceOf(DatabaseException.class)
                  .hasMessageContaining("read-only"));

      // Read-only nested inside active write transaction joins outer write transaction
      String insideWrite =
          db.inTransaction(
              () ->
                  db.inTransactionReadOnly(
                      () -> db.queryOne("SELECT name FROM notes", NAME_MAPPER).orElseThrow()));
      assertThat(insideWrite).isEqualTo("writer-note");

      // Nested write inside read-only throws; nested read-only rejects updates
      db.inTransactionVoid(
          tx -> {
            assertThatThrownBy(
                    () ->
                        db.inTransactionReadOnly(
                            () -> {
                              tx.queryOne("SELECT name FROM notes", NAME_MAPPER);
                              return db.inTransactionReadOnly(t -> t.update("DELETE FROM notes"));
                            }))
                .isInstanceOf(DatabaseException.class);
          });
    }

    // Single-pool writer().queryOne() inside inTransactionReadOnly() reuses active connection
    try (Database singlePool =
        Database.create(
            DatabaseConfig.builder("jdbc:h2:mem:single_pool_reentry;DB_CLOSE_DELAY=-1")
                .maximumPoolSize(1)
                .build())) {
      singlePool.execute("CREATE TABLE items (id INT PRIMARY KEY)");
      singlePool.update("INSERT INTO items (id) VALUES (42)");
      Integer found =
          singlePool.inTransactionReadOnly(
              () ->
                  singlePool
                      .writer()
                      .queryOne("SELECT id FROM items", row -> row.getInt("id"))
                      .orElseThrow());
      assertThat(found).isEqualTo(42);
    }
  }
}
