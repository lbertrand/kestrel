package io.kestrel.aot.features.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.kestrel.aot.features.jdbc.SqlStatementParser.ParsedSql;
import io.kestrel.aot.features.jdbc.SqlStatementParser.SqlPlaceholder;

import org.junit.jupiter.api.Test;

class SqlStatementParserTest {

  @Test
  void parsesSimpleAndQualifiedPlaceholdersAndSkipsLiteralsCommentsAndCasts() {
    ParsedSql parsed =
        SqlStatementParser.parse(
            """
            -- :ignored_in_line_comment
            /* :ignored_in_block_comment */
            UPDATE notes
            SET title = :note.title,
                note_body = :note.body,
                tag = ':not_a_param',
                "col:name" = :id::bigint
            WHERE id = :id AND quote = 'it''s :safe'
            """);

    assertThat(parsed.jdbcSql())
        .contains("title = ?")
        .contains("note_body = ?")
        .contains("::bigint");
    assertThat(parsed.jdbcSql()).contains("':not_a_param'").contains("'it''s :safe'");
    assertThat(parsed.placeholders())
        .containsExactly(
            new SqlPlaceholder("note", "title", ":note.title"),
            new SqlPlaceholder("note", "body", ":note.body"),
            new SqlPlaceholder("id", null, ":id"),
            new SqlPlaceholder("id", null, ":id"));
  }

  @Test
  void handlesBareColonsAndUnterminatedLiteralsOrComments() {
    assertThat(SqlStatementParser.parse("SELECT ':' FROM notes WHERE x = :").placeholders())
        .isEmpty();
    assertThat(SqlStatementParser.parse("SELECT id FROM notes -- :comment_at_eof").placeholders())
        .isEmpty();
    assertThat(SqlStatementParser.parse("SELECT id FROM notes /* :unclosed").placeholders())
        .isEmpty();
    assertThat(SqlStatementParser.parse("SELECT 'unclosed :ph").placeholders()).isEmpty();
    assertThat(SqlStatementParser.parse("SELECT a-b/c FROM notes").jdbcSql())
        .isEqualTo("SELECT a-b/c FROM notes");
  }

  @Test
  void rejectsMalformedTrailingDotPlaceholder() {
    assertThatThrownBy(() -> SqlStatementParser.parse("SELECT id FROM notes WHERE id = :note."))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Malformed SQL placeholder");
    assertThatThrownBy(() -> SqlStatementParser.parse("SELECT id FROM notes WHERE id = :note.1bad"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Malformed SQL placeholder");
  }
}
