package io.kestrel.jdbc;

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
    int pos = 0;
    while (pos < sql.length()) {
      int selectStart = findTopLevelKeyword(sql, "SELECT", pos);
      if (selectStart < 0) {
        return false;
      }
      int projStart = selectStart + "SELECT".length();
      int projectionEnd = findProjectionEnd(sql, projStart);
      if (containsWildcardProjection(sql, projStart, projectionEnd)) {
        return true;
      }
      pos = projectionEnd;
    }
    return false;
  }

  private static int findProjectionEnd(String sql, int start) {
    int end = sql.length();
    end = Math.min(end, orLen(findTopLevelKeyword(sql, "FROM", start), end));
    end = Math.min(end, orLen(findTopLevelKeyword(sql, "UNION", start), end));
    end = Math.min(end, orLen(findTopLevelKeyword(sql, "INTERSECT", start), end));
    end = Math.min(end, orLen(findTopLevelKeyword(sql, "EXCEPT", start), end));
    end = Math.min(end, orLen(findTopLevelSemicolon(sql, start), end));
    return end;
  }

  private static int orLen(int index, int fallback) {
    return index >= 0 ? index : fallback;
  }

  private static int findTopLevelSemicolon(String sql, int start) {
    int depth = 0;
    int len = sql.length();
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
      } else if (depth == 0 && c == ';') {
        return i;
      }
    }
    return -1;
  }

  private static boolean containsWildcardProjection(String sql, int start, int end) {
    int depth = 0;
    StringBuilder token = new StringBuilder();
    for (int i = start; i < end; i++) {
      char c = sql.charAt(i);
      int skipped = skipLiteralOrComment(sql, i, end);
      if (skipped > i) {
        appendSkippedPlaceholder(token, depth, c);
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

  private static void appendSkippedPlaceholder(StringBuilder token, int depth, char c) {
    if (depth == 0) {
      token.append((c == '\'' || c == '"') ? 'X' : ' ');
    }
  }

  private static boolean isWildcardItem(String rawItem) {
    String trimmed = rawItem.trim();
    String afterDistinct = stripLeadingKeyword(trimmed, "DISTINCT");
    if (afterDistinct != null) {
      String afterOn = stripLeadingKeyword(afterDistinct, "ON");
      trimmed = afterOn != null ? afterOn : afterDistinct;
    } else {
      String afterAll = stripLeadingKeyword(trimmed, "ALL");
      if (afterAll != null) {
        trimmed = afterAll;
      }
    }
    return "*".equals(trimmed) || trimmed.endsWith(".*");
  }

  private static @org.jspecify.annotations.Nullable String stripLeadingKeyword(
      String text, String keyword) {
    int kwLen = keyword.length();
    if (text.length() <= kwLen
        || !text.regionMatches(true, 0, keyword, 0, kwLen)
        || !Character.isWhitespace(text.charAt(kwLen))) {
      return null;
    }
    return text.substring(kwLen).trim();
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
