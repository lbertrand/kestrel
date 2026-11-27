package io.kestrel.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import io.kestrel.observability.HealthStatus;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class DatabaseIntegrationTest {

  enum Status {
    ACTIVE,
    ARCHIVED
  }

  @SuppressWarnings("ArrayRecordComponent")
  record ItemRow(
      long id,
      int qty,
      Integer nullableQty,
      Long nullableLong,
      double price,
      Double nullableDouble,
      float ratio,
      Float nullableFloat,
      short rank,
      Short nullableShort,
      boolean active,
      Boolean nullableActive,
      String name,
      BigDecimal amount,
      Instant createdAt,
      LocalDate dueDate,
      LocalDateTime updatedAt,
      UUID externalId,
      byte[] payload,
      Optional<String> optionalNote,
      Optional<Integer> optionalCount,
      Optional<Long> optionalRef,
      Optional<Double> optionalWeight,
      Optional<Float> optionalScore,
      Optional<Short> optionalTier,
      Optional<Boolean> optionalFlag,
      Optional<BigDecimal> optionalTax,
      Optional<Instant> optionalDeletedAt,
      Optional<LocalDate> optionalShipDate,
      Optional<LocalDateTime> optionalAuditAt,
      Optional<UUID> optionalTraceId,
      Optional<byte[]> optionalBlob) {}

  private static Database newH2Database(String name, int poolSize) {
    return Database.create(
        DatabaseConfig.builder("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1")
            .poolName(name)
            .maximumPoolSize(poolSize)
            .connectionTimeout(Duration.ofSeconds(5))
            .validationTimeout(Duration.ofSeconds(1))
            .build());
  }

  @Test
  void supportsCrudBatchTypedRowsAndHealthCheck() {
    try (Database db = newH2Database("jdbc_crud_" + UUID.randomUUID(), 4)) {
      db.start();
      db.execute(
          """
          CREATE TABLE items (
            id IDENTITY PRIMARY KEY,
            qty INT NOT NULL,
            nullable_qty INT,
            nullable_long BIGINT,
            price DOUBLE NOT NULL,
            nullable_double DOUBLE,
            ratio REAL NOT NULL,
            nullable_float REAL,
            rank SMALLINT NOT NULL,
            nullable_short SMALLINT,
            active BOOLEAN NOT NULL,
            nullable_active BOOLEAN,
            name VARCHAR(120) NOT NULL,
            status VARCHAR(32) NOT NULL,
            amount DECIMAL(10, 2),
            created_at TIMESTAMP,
            due_date DATE,
            updated_at TIMESTAMP,
            external_id UUID,
            payload VARBINARY(128),
            optional_note VARCHAR(120)
          )
          """);

      Instant now = Instant.parse("2026-11-24T09:00:00Z");
      LocalDate date = LocalDate.of(2026, 11, 24);
      LocalDateTime dateTime = LocalDateTime.of(2026, 11, 24, 9, 15, 30);
      UUID uuid = UUID.randomUUID();
      byte[] bytes = "kestrel".getBytes(StandardCharsets.UTF_8);

      OptionalLong id =
          db.insertAndReturnKey(
              """
              INSERT INTO items (
                qty, nullable_qty, nullable_long, price, nullable_double,
                ratio, nullable_float, rank, nullable_short, active,
                nullable_active, name, status, amount, created_at,
                due_date, updated_at, external_id, payload, optional_note
              ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
              """,
              5,
              null,
              99L,
              19.99,
              2.5,
              1.25f,
              null,
              (short) 3,
              (short) 7,
              true,
              null,
              "Widget",
              Status.ACTIVE,
              new BigDecimal("123.45"),
              now,
              date,
              dateTime,
              uuid,
              bytes,
              null);

      assertThat(id).isPresent();

      RowMapper<ItemRow> mapper =
          row ->
              new ItemRow(
                  row.getLong("id"),
                  row.getInt("qty"),
                  row.getNullableInt("nullable_qty"),
                  row.getNullableLong("nullable_long"),
                  row.getDouble("price"),
                  row.getNullableDouble("nullable_double"),
                  row.getFloat("ratio"),
                  row.getNullableFloat("nullable_float"),
                  row.getShort("rank"),
                  row.getNullableShort("nullable_short"),
                  row.getBoolean("active"),
                  row.getNullableBoolean("nullable_active"),
                  row.getString("name"),
                  row.getBigDecimal("amount"),
                  row.getInstant("created_at"),
                  row.getLocalDate("due_date"),
                  row.getLocalDateTime("updated_at"),
                  row.getUuid("external_id"),
                  row.getBytes("payload"),
                  row.getOptionalString("optional_note"),
                  row.getOptionalInt("nullable_qty"),
                  row.getOptionalLong("nullable_long"),
                  row.getOptionalDouble("nullable_double"),
                  row.getOptionalFloat("nullable_float"),
                  row.getOptionalShort("nullable_short"),
                  row.getOptionalBoolean("nullable_active"),
                  row.getOptionalBigDecimal("amount"),
                  row.getOptionalInstant("created_at"),
                  row.getOptionalLocalDate("due_date"),
                  row.getOptionalLocalDateTime("updated_at"),
                  row.getOptionalUuid("external_id"),
                  row.getOptionalBytes("payload"));

      final String itemColumns =
          "id, qty, nullable_qty, nullable_long, nullable_double, nullable_float, nullable_short,"
              + " nullable_active, price, ratio, rank, active, name, status, amount, created_at,"
              + " due_date, updated_at, external_id, payload, optional_note";
      Optional<ItemRow> fetched =
          db.queryOne("SELECT " + itemColumns + " FROM items WHERE id = ?", mapper, id.getAsLong());
      assertThat(fetched).isPresent();
      ItemRow item = fetched.orElseThrow();
      assertThat(item.qty()).isEqualTo(5);
      assertThat(item.nullableQty()).isNull();
      assertThat(item.nullableLong()).isEqualTo(99L);
      assertThat(item.nullableFloat()).isNull();
      assertThat(item.nullableShort()).isEqualTo((short) 7);
      assertThat(item.nullableActive()).isNull();
      assertThat(item.amount()).isEqualByComparingTo("123.45");
      assertThat(item.createdAt()).isEqualTo(now);
      assertThat(item.dueDate()).isEqualTo(date);
      assertThat(item.updatedAt()).isEqualTo(dateTime);
      assertThat(item.externalId()).isEqualTo(uuid);
      assertThat(item.payload()).isEqualTo(bytes);
      assertThat(item.optionalNote()).isEmpty();
      assertThat(item.optionalCount()).isEmpty();
      assertThat(item.optionalRef()).contains(99L);
      assertThat(item.optionalWeight()).contains(2.5);
      assertThat(item.optionalScore()).isEmpty();
      assertThat(item.optionalTier()).contains((short) 7);
      assertThat(item.optionalFlag()).isEmpty();
      assertThat(item.optionalTax()).isPresent();
      assertThat(item.optionalDeletedAt()).contains(now);
      assertThat(item.optionalShipDate()).contains(date);
      assertThat(item.optionalAuditAt()).contains(dateTime);
      assertThat(item.optionalTraceId()).contains(uuid);
      assertThat(item.optionalBlob()).isPresent();

      assertThat(db.queryOne("SELECT " + itemColumns + " FROM items WHERE id = ?", mapper, -999L))
          .isEmpty();
      assertThat(
              db.queryOne(
                  "SELECT nullable_qty FROM items WHERE id = ?",
                  r -> r.isNull("nullable_qty"),
                  id.getAsLong()))
          .contains(true);

      int[] counts =
          db.batchUpdate(
              "INSERT INTO items (qty, price, ratio, rank, active, name, status) VALUES (?, ?, ?, ?, ?, ?, ?)",
              List.of(
                  new Object[] {1, 2.0, 1.0f, (short) 1, true, "A", Status.ACTIVE},
                  new Object[] {2, 3.0, 1.0f, (short) 2, false, "B", Status.ARCHIVED}));
      assertThat(counts).containsExactly(1, 1);

      assertThat(db.query("SELECT " + itemColumns + " FROM items ORDER BY id", mapper)).hasSize(3);
      assertThatThrownBy(() -> db.queryOne("SELECT " + itemColumns + " FROM items", mapper))
          .isInstanceOf(DatabaseException.class)
          .hasMessageContaining("multiple rows");

      int updated = db.update("UPDATE items SET name = ? WHERE id = ?", "Updated", id.getAsLong());
      assertThat(updated).isEqualTo(1);
      assertThat(db.batchUpdate("UPDATE items SET name = ?", List.of())).isEmpty();

      assertThat(db.poolName()).startsWith("jdbc_crud_");
      var health = DatabaseHealthCheck.of(db).check();
      assertThat(health.status()).isEqualTo(HealthStatus.UP);
      assertThat(health.details()).containsKey("pool");
      assertThat(db.stats().totalConnections()).isGreaterThanOrEqualTo(1);
    }
  }

  @Test
  void coversNullColumnsInvalidColumnsAndErrorPaths() {
    io.kestrel.Config cfg =
        key ->
            "db.url".equals(key)
                ? Optional.of("jdbc:h2:mem:jdbc_err_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1")
                : Optional.empty();
    try (Database db = Database.fromConfig(cfg, "db")) {
      db.execute(
          "CREATE TABLE nulls_test (id INT PRIMARY KEY, ts TIMESTAMP, dt DATE, u_col VARCHAR(64))");
      UUID stringUuid = UUID.randomUUID();
      db.update("INSERT INTO nulls_test (id, ts, dt, u_col) VALUES (1, NULL, NULL, NULL)");
      db.update(
          "INSERT INTO nulls_test (id, ts, dt, u_col) VALUES (2, NULL, NULL, ?)",
          stringUuid.toString());

      db.queryOne(
          "SELECT id, ts, dt, u_col FROM nulls_test WHERE id = 1",
          row -> {
            assertThat(row.getInstant("ts")).isNull();
            assertThat(row.getLocalDate("dt")).isNull();
            assertThat(row.getLocalDateTime("ts")).isNull();
            assertThat(row.getUuid("u_col")).isNull();
            assertThat(row.isNull("ts")).isTrue();
            return null;
          });

      assertThat(
              db.queryOne("SELECT u_col FROM nulls_test WHERE id = 2", row -> row.getUuid("u_col")))
          .contains(stringUuid);

      assertThatThrownBy(
              () ->
                  db.queryOne(
                      "SELECT id FROM nulls_test WHERE id = 1", r -> r.getInt("missing_col")))
          .isInstanceOf(DatabaseException.class);
      assertThatThrownBy(
              () ->
                  db.queryOne(
                      "SELECT id FROM nulls_test WHERE id = 1", r -> r.getString("missing_col")))
          .isInstanceOf(DatabaseException.class);
      assertThatThrownBy(
              () ->
                  db.queryOne(
                      "SELECT id FROM nulls_test WHERE id = 1", r -> r.getNullableInt("missing")))
          .isInstanceOf(DatabaseException.class);
      assertThatThrownBy(
              () ->
                  db.queryOne(
                      "SELECT id FROM nulls_test WHERE id = 1", r -> r.getNullableLong("missing")))
          .isInstanceOf(DatabaseException.class);
      assertThatThrownBy(
              () ->
                  db.queryOne(
                      "SELECT id FROM nulls_test WHERE id = 1",
                      r -> r.getNullableDouble("missing")))
          .isInstanceOf(DatabaseException.class);
      assertThatThrownBy(
              () ->
                  db.queryOne(
                      "SELECT id FROM nulls_test WHERE id = 1", r -> r.getNullableFloat("missing")))
          .isInstanceOf(DatabaseException.class);
      assertThatThrownBy(
              () ->
                  db.queryOne(
                      "SELECT id FROM nulls_test WHERE id = 1", r -> r.getNullableShort("missing")))
          .isInstanceOf(DatabaseException.class);
      assertThatThrownBy(
              () ->
                  db.queryOne(
                      "SELECT id FROM nulls_test WHERE id = 1",
                      r -> r.getNullableBoolean("missing")))
          .isInstanceOf(DatabaseException.class);
      assertThatThrownBy(
              () ->
                  db.queryOne("SELECT id FROM nulls_test WHERE id = 1", r -> r.getLong("missing")))
          .isInstanceOf(DatabaseException.class);
      assertThatThrownBy(
              () ->
                  db.queryOne(
                      "SELECT id FROM nulls_test WHERE id = 1", r -> r.getDouble("missing")))
          .isInstanceOf(DatabaseException.class);
      assertThatThrownBy(
              () ->
                  db.queryOne("SELECT id FROM nulls_test WHERE id = 1", r -> r.getFloat("missing")))
          .isInstanceOf(DatabaseException.class);
      assertThatThrownBy(
              () ->
                  db.queryOne("SELECT id FROM nulls_test WHERE id = 1", r -> r.getShort("missing")))
          .isInstanceOf(DatabaseException.class);
      assertThatThrownBy(
              () ->
                  db.queryOne(
                      "SELECT id FROM nulls_test WHERE id = 1", r -> r.getBoolean("missing")))
          .isInstanceOf(DatabaseException.class);
      assertThatThrownBy(
              () ->
                  db.queryOne(
                      "SELECT id FROM nulls_test WHERE id = 1", r -> r.getBigDecimal("missing")))
          .isInstanceOf(DatabaseException.class);
      assertThatThrownBy(
              () ->
                  db.queryOne(
                      "SELECT id FROM nulls_test WHERE id = 1", r -> r.getInstant("missing")))
          .isInstanceOf(DatabaseException.class);
      assertThatThrownBy(
              () ->
                  db.queryOne(
                      "SELECT id FROM nulls_test WHERE id = 1", r -> r.getLocalDate("missing")))
          .isInstanceOf(DatabaseException.class);
      assertThatThrownBy(
              () ->
                  db.queryOne(
                      "SELECT id FROM nulls_test WHERE id = 1", r -> r.getLocalDateTime("missing")))
          .isInstanceOf(DatabaseException.class);
      assertThatThrownBy(
              () ->
                  db.queryOne("SELECT id FROM nulls_test WHERE id = 1", r -> r.getUuid("missing")))
          .isInstanceOf(DatabaseException.class);
      assertThatThrownBy(
              () ->
                  db.queryOne("SELECT id FROM nulls_test WHERE id = 1", r -> r.getBytes("missing")))
          .isInstanceOf(DatabaseException.class);
      assertThatThrownBy(
              () -> db.queryOne("SELECT id FROM nulls_test WHERE id = 1", r -> r.isNull("missing")))
          .isInstanceOf(DatabaseException.class);
      assertThatThrownBy(
              () -> db.queryOne("SELECT id FROM nulls_test WHERE id = 1", r -> r.getUuid("id")))
          .isInstanceOf(DatabaseException.class);

      assertThatThrownBy(() -> db.query("SELECT id FROM missing_tbl", r -> r.getInt("id")))
          .isInstanceOf(DatabaseException.class);
      assertThatThrownBy(() -> db.execute("INVALID SQL")).isInstanceOf(DatabaseException.class);
      assertThatThrownBy(() -> db.insertAndReturnKey("INSERT INTO missing_tbl VALUES (1)"))
          .isInstanceOf(DatabaseException.class);
      assertThatThrownBy(
              () ->
                  db.batchUpdate(
                      "INSERT INTO missing_tbl VALUES (?)", List.<Object[]>of(new Object[] {1})))
          .isInstanceOf(DatabaseException.class);
    }

    DatabaseException simple = new DatabaseException("simple");
    assertThat(simple.sqlState()).isNull();
    assertThat(simple.errorCode()).isZero();
    DatabaseException wrapped = new DatabaseException("wrapped", new RuntimeException("cause"));
    assertThat(wrapped.sqlState()).isNull();
  }

  @Test
  void supportsTransactionsCommitRollbackAndLifecycle() {
    Database db = newH2Database("jdbc_tx_" + UUID.randomUUID(), 2);
    db.execute("CREATE TABLE accounts (id INT PRIMARY KEY, balance INT NOT NULL)");
    db.update("INSERT INTO accounts (id, balance) VALUES (?, ?)", 1, 100);

    db.inTransactionVoid(
        tx -> {
          tx.execute(
              "CREATE TABLE IF NOT EXISTS tx_notes (id IDENTITY PRIMARY KEY, title VARCHAR(50))");
          tx.insertAndReturnKey("INSERT INTO tx_notes (title) VALUES (?)", "first");
          tx.batchUpdate(
              "INSERT INTO tx_notes (title) VALUES (?)",
              List.<Object[]>of(new Object[] {"second"}));
          assertThat(tx.query("SELECT title FROM tx_notes", r -> r.getString("title"))).hasSize(2);
          assertThat(
                  tx.queryOne(
                      "SELECT title FROM tx_notes WHERE title = ?",
                      r -> r.getString("title"),
                      "first"))
              .contains("first");
          tx.update("UPDATE accounts SET balance = ? WHERE id = ?", 150, 1);
        });
    assertThat(
            db.queryOne("SELECT balance FROM accounts WHERE id = ?", r -> r.getInt("balance"), 1))
        .contains(150);

    db.inTransaction(
        tx -> {
          tx.update("UPDATE accounts SET balance = ? WHERE id = ?", 999, 1);
          tx.setRollbackOnly();
          return null;
        });
    assertThat(
            db.queryOne("SELECT balance FROM accounts WHERE id = ?", r -> r.getInt("balance"), 1))
        .contains(150);

    assertThatThrownBy(
            () ->
                db.inTransaction(
                    tx -> {
                      tx.update("UPDATE accounts SET balance = ? WHERE id = ?", 0, 1);
                      throw new IllegalStateException("boom");
                    }))
        .isInstanceOf(IllegalStateException.class);
    assertThat(
            db.queryOne("SELECT balance FROM accounts WHERE id = ?", r -> r.getInt("balance"), 1))
        .contains(150);

    assertThatThrownBy(() -> db.update("INSERT INTO nonexistent VALUES (1)"))
        .isInstanceOf(DatabaseException.class)
        .satisfies(
            ex -> {
              DatabaseException de = (DatabaseException) ex;
              assertThat(de.sqlState()).isNotBlank();
            });

    db.stop(Duration.ofSeconds(1));
    db.close(); // idempotent
    assertThat(db.isClosed()).isTrue();
    assertThat(db.isHealthy()).isFalse();
    assertThat(db.stats()).isEqualTo(new DatabaseStats(0, 0, 0, 0));
    assertThat(DatabaseHealthCheck.of(db).check().status()).isEqualTo(HealthStatus.DOWN);
    assertThatThrownBy(db::start).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> db.execute("SELECT 1")).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void handlesVirtualThreadBurstThroughBoundedPool() throws Exception {
    try (Database db = newH2Database("jdbc_vt_" + UUID.randomUUID(), 4)) {
      db.execute("CREATE TABLE counters (id INT PRIMARY KEY, val INT NOT NULL)");
      db.update("INSERT INTO counters (id, val) VALUES (1, 0)");

      try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
        List<Future<Integer>> futures = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
          futures.add(
              executor.submit(
                  () -> {
                    db.queryOne("SELECT val FROM counters WHERE id = ?", r -> r.getInt("val"), 1);
                    return db.update("UPDATE counters SET val = val + 1 WHERE id = 1");
                  }));
        }
        for (Future<Integer> future : futures) {
          assertThat(future.get()).isEqualTo(1);
        }
      }

      assertThat(db.queryOne("SELECT val FROM counters WHERE id = ?", r -> r.getInt("val"), 1))
          .contains(40);
    }
  }
}
