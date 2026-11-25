package io.kestrel.jdbc;

import java.util.Locale;

/**
 * Zero-reflection SQL guardrails for programmatic and AOT {@link Database} queries.
 *
 * <p>Rejects top-level {@code SELECT *} / {@code alias.*} projections when enabled, while
 * permitting {@code COUNT(*)}, arithmetic expressions such as {@code (a * b)}, and string literals.
 */
final class SqlGuard {

  private SqlGuard() {}

  static void validateQuery(String sql, boolean forbidSelectStar) {
    if (!forbidSelectStar || sql.indexOf('*') < 0) {
      return;
    }
    if (hasTopLevelSelectStar(sql)) {
      throw new DatabaseException(
          "SELECT * is forbidden; specify explicit columns (or configure"
              + " DatabaseConfig.Builder#allowSelectStar())");
    }
  }

  static boolean hasTopLevelSelectStar(String sql) {
    int selectStart = findTopLevelKeyword(sql, "SELECT", 0);
    if (selectStart < 0) {
      return false;
    }
    int pos = selectStart + "SELECT".length();
    int fromPos = findTopLevelKeyword(sql, "FROM", pos);
    int projectionEnd = fromPos >= 0 ? fromPos : sql.length();
    return containsWildcardProjection(sql, pos, projectionEnd);
  }

  private static boolean containsWildcardProjection(String sql, int start, int end) {
    int depth = 0;
    StringBuilder token = new StringBuilder();
    for (int i = start; i < end; i++) {
      char c = sql.charAt(i);
      int skipped = skipLiteralOrComment(sql, i, end);
      if (skipped > i) {
        token.setLength(0);
        i = skipped;
        continue;
      }
      if (c == '(') {
        depth++;
      } else if (c == ')' && depth > 0) {
        depth--;
      } else if (depth == 0 && c == ',') {
        if (isWildcardItem(token.toString())) {
          return true;
        }
        token.setLength(0);
      } else if (depth == 0) {
        token.append(c);
      }
    }
    return isWildcardItem(token.toString());
  }

  private static boolean isWildcardItem(String rawItem) {
    String trimmed = rawItem.trim();
    String upper = trimmed.toUpperCase(Locale.ROOT);
    if (upper.startsWith("DISTINCT ") || upper.startsWith("DISTINCT\t")) {
      trimmed = trimmed.substring("DISTINCT".length()).trim();
    } else if (upper.startsWith("ALL ") || upper.startsWith("ALL\t")) {
      trimmed = trimmed.substring("ALL".length()).trim();
    }
    return "*".equals(trimmed) || trimmed.endsWith(".*");
  }

  private static int findTopLevelKeyword(String sql, String keyword, int start) {
    int depth = 0;
    int len = sql.length();
    int kwLen = keyword.length();
    for (int i = start; i < len; i++) {
      int skipped = skipLiteralOrComment(sql, i, len);
      if (skipped > i) {
        i = skipped;
        continue;
      }
      char c = sql.charAt(i);
      if (c == '(') {
        depth++;
      } else if (c == ')' && depth > 0) {
        depth--;
      } else if (depth == 0 && matchesKeyword(sql, i, keyword, kwLen)) {
        return i;
      }
    }
    return -1;
  }

  private static boolean matchesKeyword(String sql, int pos, String keyword, int kwLen) {
    if (pos + kwLen > sql.length()) {
      return false;
    }
    if (!sql.regionMatches(true, pos, keyword, 0, kwLen)) {
      return false;
    }
    boolean leftBoundary = pos == 0 || !isIdentifierChar(sql.charAt(pos - 1));
    int after = pos + kwLen;
    boolean rightBoundary = after == sql.length() || !isIdentifierChar(sql.charAt(after));
    return leftBoundary && rightBoundary;
  }

  private static int skipLiteralOrComment(String sql, int index, int limit) {
    char c = sql.charAt(index);
    if (c == '\'' || c == '"') {
      return scanQuoted(sql, index, limit, c);
    }
    return skipComment(sql, index, limit, c);
  }

  private static int skipComment(String sql, int index, int limit, char c) {
    if (index + 1 >= limit) {
      return index;
    }
    char next = sql.charAt(index + 1);
    if (c == '-' && next == '-') {
      int nl = sql.indexOf('\n', index + 2);
      return nl < 0 ? limit - 1 : nl;
    }
    if (c == '/' && next == '*') {
      int end = sql.indexOf("*/", index + 2);
      return end < 0 ? limit - 1 : end + 1;
    }
    return index;
  }

  private static int scanQuoted(String sql, int start, int limit, char quote) {
    for (int i = start + 1; i < limit; i++) {
      if (sql.charAt(i) == quote) {
        if (i + 1 < limit && sql.charAt(i + 1) == quote) {
          i++;
          continue;
        }
        return i;
      }
    }
    return limit - 1;
  }

  private static boolean isIdentifierChar(char c) {
    return Character.isLetterOrDigit(c) || c == '_';
  }
}
