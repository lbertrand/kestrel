package io.kestrel.aot.features.jdbc;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;

import org.jspecify.annotations.Nullable;

/**
 * Compile-time SQL projection hygiene validator for {@code @Query} methods: rejects {@code SELECT
 * *} and verifies that selected columns align with {@code @RowMapped} target record components.
 */
final class SqlProjectionValidator {

  private static final Pattern ALIAS_PATTERN =
      Pattern.compile("(?is)^.+\\s+AS\\s+[\"`]?([A-Za-z_][A-Za-z0-9_]*)[\"`]?$");
  private static final Pattern SIMPLE_COLUMN_PATTERN =
      Pattern.compile("^(?:[A-Za-z_][A-Za-z0-9_]*\\.)?[\"`]?([A-Za-z_][A-Za-z0-9_]*)[\"`]?$");

  private SqlProjectionValidator() {}

  static Optional<String> validate(String sql, @Nullable TypeElement rowMappedTarget) {
    int selectPos = findTopLevelKeyword(sql, "SELECT", 0);
    if (selectPos < 0) {
      return Optional.empty();
    }
    int projStart = selectPos + "SELECT".length();
    int fromPos = findTopLevelKeyword(sql, "FROM", projStart);
    int projEnd = fromPos >= 0 ? fromPos : sql.length();
    List<String> rawItems = splitTopLevelProjection(sql, projStart, projEnd);

    for (String item : rawItems) {
      String stripped = stripSelectModifier(item);
      if ("*".equals(stripped) || stripped.endsWith(".*")) {
        return Optional.of("SELECT * is forbidden in @Query; list explicit columns");
      }
    }
    if (rowMappedTarget == null) {
      return Optional.empty();
    }
    return validateColumnsAgainstRecord(rawItems, rowMappedTarget);
  }

  static @Nullable String extractSingleScalarColumn(String sql) {
    int selectPos = findTopLevelKeyword(sql, "SELECT", 0);
    if (selectPos < 0) {
      return null;
    }
    int projStart = selectPos + "SELECT".length();
    int fromPos = findTopLevelKeyword(sql, "FROM", projStart);
    int projEnd = fromPos >= 0 ? fromPos : sql.length();
    List<String> rawItems = splitTopLevelProjection(sql, projStart, projEnd);
    if (rawItems.size() != 1) {
      return null;
    }
    return extractProjectionName(stripSelectModifier(rawItems.getFirst()));
  }

  private static Optional<String> validateColumnsAgainstRecord(
      List<String> rawItems, TypeElement recordType) {
    Set<String> selected = new LinkedHashSet<>();
    for (String item : rawItems) {
      String col = extractProjectionName(stripSelectModifier(item));
      if (col == null) {
        return Optional.of(
            "SQL expression '"
                + item.trim()
                + "' in @Query must declare an explicit 'AS <alias>' to map to @"
                + "RowMapped record "
                + recordType.getSimpleName());
      }
      selected.add(col.toLowerCase(Locale.ROOT));
    }

    Set<String> expected = new LinkedHashSet<>();
    for (RecordComponentElement comp : recordType.getRecordComponents()) {
      expected.add(RowMapperClassGenerator.resolveColumnName(comp).toLowerCase(Locale.ROOT));
    }

    List<String> extra = selected.stream().filter(c -> !expected.contains(c)).toList();
    if (!extra.isEmpty()) {
      return Optional.of(
          "@Query selects unmapped column(s) "
              + extra
              + " not present on @RowMapped record "
              + recordType.getSimpleName());
    }
    List<String> missing = expected.stream().filter(c -> !selected.contains(c)).toList();
    if (!missing.isEmpty()) {
      return Optional.of(
          "@Query omits column(s) "
              + missing
              + " required by @RowMapped record "
              + recordType.getSimpleName());
    }
    return Optional.empty();
  }

  private static @Nullable String extractProjectionName(String item) {
    Matcher aliasMatcher = ALIAS_PATTERN.matcher(item);
    if (aliasMatcher.matches()) {
      return aliasMatcher.group(1);
    }
    Matcher colMatcher = SIMPLE_COLUMN_PATTERN.matcher(item);
    if (colMatcher.matches()) {
      return colMatcher.group(1);
    }
    return null;
  }

  private static String stripSelectModifier(String rawItem) {
    String trimmed = rawItem.trim();
    String upper = trimmed.toUpperCase(Locale.ROOT);
    if (upper.startsWith("DISTINCT ") || upper.startsWith("DISTINCT\t")) {
      return trimmed.substring("DISTINCT".length()).trim();
    }
    if (upper.startsWith("ALL ") || upper.startsWith("ALL\t")) {
      return trimmed.substring("ALL".length()).trim();
    }
    return trimmed;
  }

  private static List<String> splitTopLevelProjection(String sql, int start, int end) {
    List<String> items = new ArrayList<>();
    StringBuilder current = new StringBuilder();
    int depth = 0;
    for (int i = start; i < end; i++) {
      int skipped = skipLiteralOrComment(sql, i, end, current);
      if (skipped > i) {
        i = skipped - 1;
        continue;
      }
      char c = sql.charAt(i);
      if (c == '(') {
        depth++;
        current.append(c);
      } else if (c == ')') {
        if (depth > 0) {
          depth--;
        }
        current.append(c);
      } else if (depth == 0 && c == ',') {
        items.add(current.toString());
        current.setLength(0);
      } else {
        current.append(c);
      }
    }
    if (!current.isEmpty()) {
      items.add(current.toString());
    }
    return items;
  }

  private static int findTopLevelKeyword(String sql, String keyword, int start) {
    int depth = 0;
    int len = sql.length();
    int kwLen = keyword.length();
    for (int i = start; i < len; i++) {
      int skipped = skipLiteralOrComment(sql, i, len, null);
      if (skipped > i) {
        i = skipped - 1;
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
    if (pos + kwLen > sql.length() || !sql.regionMatches(true, pos, keyword, 0, kwLen)) {
      return false;
    }
    boolean leftOk = pos == 0 || !isIdentifierChar(sql.charAt(pos - 1));
    int after = pos + kwLen;
    boolean rightOk = after == sql.length() || !isIdentifierChar(sql.charAt(after));
    return leftOk && rightOk;
  }

  private static int skipLiteralOrComment(
      String sql, int index, int limit, @Nullable StringBuilder copyTo) {
    char c = sql.charAt(index);
    if (c == '\'' || c == '"') {
      return scanQuoted(sql, index, limit, c, copyTo);
    }
    return skipComment(sql, index, limit, c, copyTo);
  }

  private static int skipComment(
      String sql, int index, int limit, char c, @Nullable StringBuilder copyTo) {
    if (index + 1 >= limit) {
      return index;
    }
    char next = sql.charAt(index + 1);
    if (c == '-' && next == '-') {
      int nl = sql.indexOf('\n', index + 2);
      int end = nl < 0 ? limit : nl + 1;
      appendSpaceIfNeeded(copyTo);
      return end;
    }
    if (c == '/' && next == '*') {
      int close = sql.indexOf("*/", index + 2);
      int end = close < 0 ? limit : close + 2;
      appendSpaceIfNeeded(copyTo);
      return end;
    }
    return index;
  }

  private static void appendSpaceIfNeeded(@Nullable StringBuilder copyTo) {
    if (copyTo != null) {
      copyTo.append(' ');
    }
  }

  private static int scanQuoted(
      String sql, int start, int limit, char quote, @Nullable StringBuilder copyTo) {
    if (copyTo != null) {
      copyTo.append(quote);
    }
    int i = start + 1;
    while (i < limit) {
      char c = sql.charAt(i);
      if (copyTo != null) {
        copyTo.append(c);
      }
      i++;
      if (c == quote) {
        if (i < limit && sql.charAt(i) == quote) {
          if (copyTo != null) {
            copyTo.append(quote);
          }
          i++;
        } else {
          return i;
        }
      }
    }
    return limit;
  }

  private static boolean isIdentifierChar(char c) {
    return Character.isLetterOrDigit(c) || c == '_';
  }
}
