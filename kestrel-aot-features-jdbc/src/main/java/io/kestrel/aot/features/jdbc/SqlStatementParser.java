package io.kestrel.aot.features.jdbc;

import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * Compile-time SQL named placeholder parser that rewrites {@code :name} and {@code
 * :param.component} tokens into positional {@code ?} JDBC parameters.
 */
final class SqlStatementParser {

  record SqlPlaceholder(String rootName, @Nullable String componentName, String rawToken) {}

  record ParsedSql(String jdbcSql, List<SqlPlaceholder> placeholders) {}

  private SqlStatementParser() {}

  static ParsedSql parse(String sql) {
    StringBuilder out = new StringBuilder(sql.length());
    List<SqlPlaceholder> placeholders = new ArrayList<>();
    int len = sql.length();
    int i = 0;
    while (i < len) {
      int skipped = copyLiteralOrComment(sql, i, len, out);
      if (skipped > i) {
        i = skipped;
        continue;
      }
      char c = sql.charAt(i);
      if (c == ':') {
        i = parseColonToken(sql, i, len, out, placeholders);
      } else {
        out.append(c);
        i++;
      }
    }
    return new ParsedSql(out.toString(), List.copyOf(placeholders));
  }

  private static int parseColonToken(
      String sql, int index, int len, StringBuilder out, List<SqlPlaceholder> placeholders) {
    if (index + 1 < len && sql.charAt(index + 1) == ':') {
      out.append("::");
      return index + 2;
    }
    if (index + 1 >= len || !isIdentStart(sql.charAt(index + 1))) {
      out.append(':');
      return index + 1;
    }
    int rootStart = index + 1;
    int pos = scanIdentifier(sql, rootStart, len);
    String root = sql.substring(rootStart, pos);
    String component = null;
    if (pos < len && sql.charAt(pos) == '.') {
      int compStart = pos + 1;
      if (compStart >= len || !isIdentStart(sql.charAt(compStart))) {
        throw new IllegalArgumentException("Malformed SQL placeholder ':" + root + ".'");
      }
      pos = scanIdentifier(sql, compStart, len);
      component = sql.substring(compStart, pos);
    }
    String raw = sql.substring(index, pos);
    placeholders.add(new SqlPlaceholder(root, component, raw));
    out.append('?');
    return pos;
  }

  private static int copyLiteralOrComment(String sql, int i, int len, StringBuilder out) {
    char c = sql.charAt(i);
    if (c == '\'' || c == '"') {
      return copyQuoted(sql, i, len, c, out);
    }
    return copyComment(sql, i, len, c, out);
  }

  private static int copyComment(String sql, int i, int len, char c, StringBuilder out) {
    if (i + 1 >= len) {
      return i;
    }
    char next = sql.charAt(i + 1);
    if (c == '-' && next == '-') {
      int nl = sql.indexOf('\n', i + 2);
      int end = nl < 0 ? len : nl + 1;
      out.append(sql, i, end);
      return end;
    }
    if (c == '/' && next == '*') {
      int close = sql.indexOf("*/", i + 2);
      int end = close < 0 ? len : close + 2;
      out.append(sql, i, end);
      return end;
    }
    return i;
  }

  private static int copyQuoted(String sql, int start, int len, char quote, StringBuilder out) {
    out.append(quote);
    int i = start + 1;
    while (i < len) {
      char c = sql.charAt(i);
      out.append(c);
      i++;
      if (c == quote) {
        if (i < len && sql.charAt(i) == quote) {
          out.append(quote);
          i++;
        } else {
          return i;
        }
      }
    }
    return len;
  }

  private static int scanIdentifier(String sql, int start, int len) {
    int pos = start;
    while (pos < len && isIdentPart(sql.charAt(pos))) {
      pos++;
    }
    return pos;
  }

  private static boolean isIdentStart(char c) {
    return Character.isLetter(c) || c == '_';
  }

  private static boolean isIdentPart(char c) {
    return Character.isLetterOrDigit(c) || c == '_';
  }
}
