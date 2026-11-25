package io.kestrel.aot.features.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SqlProjectionValidatorTest {

  @Test
  void rejectsSelectStarAndQualifiedWildcard() {
    assertThat(SqlProjectionValidator.validate("SELECT * FROM notes", null))
        .isPresent()
        .get()
        .asString()
        .contains("SELECT * is forbidden");
    assertThat(SqlProjectionValidator.validate("SELECT DISTINCT n.* FROM notes n", null))
        .isPresent()
        .get()
        .asString()
        .contains("SELECT * is forbidden");
    assertThat(SqlProjectionValidator.validate("SELECT ALL * FROM notes", null))
        .isPresent()
        .get()
        .asString()
        .contains("SELECT * is forbidden");
  }

  @Test
  void allowsCountStarArithmeticCtesCommentsAndExtractsScalarColumn() {
    assertThat(SqlProjectionValidator.validate("SELECT COUNT(*) AS total FROM notes", null))
        .isEmpty();
    assertThat(SqlProjectionValidator.validate("SELECT id, (qty * 2) AS doubled FROM items", null))
        .isEmpty();
    assertThat(
            SqlProjectionValidator.validate(
                "WITH cte AS (SELECT id FROM notes) SELECT ALL id, 'a''b' AS lit /* c */ FROM cte"
                    + " -- end",
                null))
        .isEmpty();
    assertThat(
            SqlProjectionValidator.validate(
                "SELECT id, \"name\" -- line\n /* block */ FROM notes", null))
        .isEmpty();
    assertThat(SqlProjectionValidator.validate("CALL some_proc()", null)).isEmpty();
    assertThat(SqlProjectionValidator.validate("SELECT 'unclosed FROM notes", null)).isEmpty();
    assertThat(SqlProjectionValidator.validate("SELECT id /* unclosed FROM notes", null)).isEmpty();

    assertThat(
            SqlProjectionValidator.extractSingleScalarColumn("SELECT COUNT(*) AS total FROM notes"))
        .isEqualTo("total");
    assertThat(SqlProjectionValidator.extractSingleScalarColumn("SELECT n.title FROM notes n"))
        .isEqualTo("title");
    assertThat(SqlProjectionValidator.extractSingleScalarColumn("SELECT COUNT(*) FROM notes"))
        .isNull();
    assertThat(SqlProjectionValidator.extractSingleScalarColumn("SELECT a, b FROM notes")).isNull();
    assertThat(SqlProjectionValidator.extractSingleScalarColumn("CALL some_proc()")).isNull();
  }
}
