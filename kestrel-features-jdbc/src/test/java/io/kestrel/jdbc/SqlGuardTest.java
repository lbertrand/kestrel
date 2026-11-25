package io.kestrel.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class SqlGuardTest {

  @Test
  void rejectsTopLevelSelectStarAndQualifiedWildcards() {
    assertThatThrownBy(() -> SqlGuard.validateQuery("SELECT * FROM items", true))
        .isInstanceOf(DatabaseException.class)
        .hasMessageContaining("SELECT * is forbidden");
    assertThatThrownBy(() -> SqlGuard.validateQuery("select distinct * from items", true))
        .isInstanceOf(DatabaseException.class);
    assertThatThrownBy(() -> SqlGuard.validateQuery("SELECT i.* FROM items i", true))
        .isInstanceOf(DatabaseException.class);
    assertThatThrownBy(() -> SqlGuard.validateQuery("SELECT id, i.* FROM items i", true))
        .isInstanceOf(DatabaseException.class);
    assertThatThrownBy(
            () ->
                SqlGuard.validateQuery(
                    "WITH cte AS (SELECT id FROM items) SELECT * FROM cte", true))
        .isInstanceOf(DatabaseException.class);
  }

  @Test
  void allowsAggregatesArithmeticLiteralsCommentsAndWhenDisabled() {
    assertThatCode(() -> SqlGuard.validateQuery("SELECT COUNT(*) FROM items", true))
        .doesNotThrowAnyException();
    assertThatCode(
            () -> SqlGuard.validateQuery("SELECT id, (price * 2) AS doubled FROM items", true))
        .doesNotThrowAnyException();
    assertThatCode(() -> SqlGuard.validateQuery("SELECT '*' AS star FROM items", true))
        .doesNotThrowAnyException();
    assertThatCode(() -> SqlGuard.validateQuery("/* * */ SELECT id FROM items -- *", true))
        .doesNotThrowAnyException();
    assertThatCode(() -> SqlGuard.validateQuery("SELECT * FROM items", false))
        .doesNotThrowAnyException();
  }

  @Test
  void databaseEnforcesSelectStarByDefaultAndRespectsAllowSelectStar() {
    String url = "jdbc:h2:mem:sql_guard_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1";
    try (Database strictDb = Database.create(DatabaseConfig.builder(url).build())) {
      strictDb.execute("CREATE TABLE t (id INT PRIMARY KEY, name VARCHAR(32))");
      strictDb.update("INSERT INTO t (id, name) VALUES (1, 'a')");

      assertThatThrownBy(() -> strictDb.query("SELECT * FROM t", r -> r.getInt("id")))
          .isInstanceOf(DatabaseException.class)
          .hasMessageContaining("SELECT *");
      assertThatThrownBy(
              () ->
                  strictDb.inTransaction(
                      tx -> tx.queryOne("SELECT * FROM t WHERE id = 1", r -> r.getInt("id"))))
          .isInstanceOf(DatabaseException.class)
          .hasMessageContaining("SELECT *");
      assertThat(strictDb.query("SELECT id FROM t", r -> r.getInt("id"))).containsExactly(1);
    }

    io.kestrel.Config allowCfg =
        key ->
            switch (key) {
              case "db.url" -> Optional.of(url);
              case "db.forbid-select-star" -> Optional.of("false");
              default -> Optional.empty();
            };
    try (Database lenientDb = Database.fromConfig(allowCfg, "db")) {
      assertThat(lenientDb.query("SELECT * FROM t", r -> r.getInt("id"))).containsExactly(1);
    }
    assertThat(DatabaseConfig.builder(url).allowSelectStar().build().forbidSelectStar()).isFalse();
  }
}
