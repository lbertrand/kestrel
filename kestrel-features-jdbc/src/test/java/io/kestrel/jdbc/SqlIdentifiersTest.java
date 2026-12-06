package io.kestrel.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class SqlIdentifiersTest {

  @Test
  void validatesSingleIdentifiersAndTableNames() {
    assertThat(SqlIdentifiers.isValidIdentifier("kestrel_outbox")).isTrue();
    assertThat(SqlIdentifiers.isValidIdentifier(" _t1 ")).isTrue();
    assertThat(SqlIdentifiers.isValidIdentifier(null)).isFalse();
    assertThat(SqlIdentifiers.isValidIdentifier("")).isFalse();
    assertThat(SqlIdentifiers.isValidIdentifier("123_abc")).isFalse();
    assertThat(SqlIdentifiers.isValidIdentifier("public.users")).isFalse();

    assertThat(SqlIdentifiers.isValidTableName("users")).isTrue();
    assertThat(SqlIdentifiers.isValidTableName("public.schema_history")).isTrue();
    assertThat(SqlIdentifiers.isValidTableName(null)).isFalse();
    assertThat(SqlIdentifiers.isValidTableName(" ")).isFalse();
    assertThat(SqlIdentifiers.isValidTableName("a.b.c")).isFalse();
    assertThat(SqlIdentifiers.isValidTableName("public.1bad")).isFalse();
    assertThat(SqlIdentifiers.isValidTableName("users; DROP TABLE users")).isFalse();

    assertThat(SqlIdentifiers.validateIdentifier(" locks ", "tableName")).isEqualTo("locks");
    assertThat(SqlIdentifiers.validateTableName(" public.locks ", "tableName"))
        .isEqualTo("public.locks");

    assertThatThrownBy(() -> SqlIdentifiers.validateIdentifier(null, "tableName"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("blank");
    assertThatThrownBy(() -> SqlIdentifiers.validateIdentifier("1bad", "tableName"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("[A-Za-z_][A-Za-z0-9_]*");
    assertThatThrownBy(() -> SqlIdentifiers.validateTableName(" ", "tableName"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("blank");
    assertThatThrownBy(() -> SqlIdentifiers.validateTableName("a.b.c", "tableName"))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
