package io.kestrel.jdbc;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

/**
 * Single-pass, zero-regex SQL script splitter supporting semicolons, line/block comments, single-
 * and double-quoted strings, and PostgreSQL dollar-quoted blocks ({@code $$...$$} or {@code
 * $tag$...$tag$}).
 */
final class SqlScriptSplitter {

  private SqlScriptSplitter() {}

  static List<String> split(String sql) {
    Objects.requireNonNull(sql, "sql must not be null");
    List<String> statements = new ArrayList<>();
    StringBuilder current = new StringBuilder();
    boolean hasCode = false;
    int len = sql.length();
    int i = 0;

    while (i < len) {
      char c = sql.charAt(i);
      if (c == ';') {
        addIfExecutable(statements, current, hasCode);
        current.setLength(0);
        hasCode = false;
        i++;
      } else {
        int nextIndex = consumeToken(sql, i, current);
        if (!isCommentStart(sql, i)) {
          hasCode = hasCode || hasNonWhitespace(sql, i, nextIndex);
        }
        i = nextIndex;
      }
    }
    addIfExecutable(statements, current, hasCode);
    return List.copyOf(statements);
  }

  private static int consumeToken(String sql, int index, StringBuilder current) {
    char c = sql.charAt(index);
    char next = index + 1 < sql.length() ? sql.charAt(index + 1) : '\0';
    if (c == '-' && next == '-') {
      return skipLineComment(sql, index + 2);
    }
    if (c == '/' && next == '*') {
      return appendBlockComment(sql, index + 2, current);
    }
    if (c == '\'' || c == '"') {
      return appendQuoted(sql, index, c, current);
    }
    if (c == '$') {
      String tag = extractDollarTag(sql, index);
      if (tag != null) {
        return appendDollarQuoted(sql, index, tag, current);
      }
    }
    current.append(c);
    return index + 1;
  }

  private static boolean isCommentStart(String sql, int index) {
    char c = sql.charAt(index);
    char next = index + 1 < sql.length() ? sql.charAt(index + 1) : '\0';
    return (c == '-' && next == '-') || (c == '/' && next == '*');
  }

  private static boolean hasNonWhitespace(String sql, int start, int end) {
    for (int i = start; i < end; i++) {
      if (!Character.isWhitespace(sql.charAt(i))) {
        return true;
      }
    }
    return false;
  }

  private static void addIfExecutable(
      List<String> statements, StringBuilder current, boolean hasCode) {
    if (!hasCode) {
      return;
    }
    String trimmed = current.toString().trim();
    if (!trimmed.isEmpty()) {
      statements.add(trimmed);
    }
  }

  private static int skipLineComment(String sql, int index) {
    int len = sql.length();
    int i = index;
    while (i < len && sql.charAt(i) != '\n') {
      i++;
    }
    return i < len ? i + 1 : len;
  }

  private static int appendBlockComment(String sql, int index, StringBuilder out) {
    int len = sql.length();
    int i = index;
    out.append("/*");
    while (i < len) {
      char c = sql.charAt(i);
      if (c == '*' && i + 1 < len && sql.charAt(i + 1) == '/') {
        out.append("*/");
        return i + 2;
      }
      out.append(c);
      i++;
    }
    return len;
  }

  private static int appendQuoted(String sql, int start, char quote, StringBuilder out) {
    int len = sql.length();
    out.append(quote);
    int i = start + 1;
    while (i < len) {
      char c = sql.charAt(i);
      out.append(c);
      if (c == quote) {
        if (i + 1 < len && sql.charAt(i + 1) == quote) {
          out.append(quote);
          i += 2;
          continue;
        }
        return i + 1;
      }
      i++;
    }
    return len;
  }

  private static @Nullable String extractDollarTag(String sql, int start) {
    int len = sql.length();
    if (start + 1 < len && sql.charAt(start + 1) == '$') {
      return "$$";
    }
    int i = start + 1;
    while (i < len) {
      char c = sql.charAt(i);
      if (c == '$') {
        return sql.substring(start, i + 1);
      }
      if (!Character.isLetterOrDigit(c) && c != '_') {
        return null;
      }
      i++;
    }
    return null;
  }

  private static int appendDollarQuoted(String sql, int start, String tag, StringBuilder out) {
    int closeIdx = sql.indexOf(tag, start + tag.length());
    if (closeIdx < 0) {
      out.append(sql, start, sql.length());
      return sql.length();
    }
    int end = closeIdx + tag.length();
    out.append(sql, start, end);
    return end;
  }
}
