package io.kestrel.jdbc;

import org.jspecify.annotations.Nullable;

/**
 * Shared zero-reflection SQL identifier and table-name validators preventing SQL injection on
 * dynamic DDL/DML table names.
 */
public final class SqlIdentifiers {

  private SqlIdentifiers() {}

  /**
   * Returns whether {@code value} (trimmed) is a valid single SQL identifier matching {@code
   * [A-Za-z_][A-Za-z0-9_]*}.
   */
  public static boolean isValidIdentifier(@Nullable String value) {
    if (value == null) {
      return false;
    }
    String trimmed = value.trim();
    return !trimmed.isEmpty() && isIdentifierSlice(trimmed, 0, trimmed.length());
  }

  /**
   * Returns whether {@code value} (trimmed) is a valid unqualified or schema-qualified SQL table
   * name matching {@code [A-Za-z_][A-Za-z0-9_]*(\.[A-Za-z_][A-Za-z0-9_]*)?}.
   */
  public static boolean isValidTableName(@Nullable String value) {
    if (value == null) {
      return false;
    }
    String trimmed = value.trim();
    if (trimmed.isEmpty()) {
      return false;
    }
    int dot = trimmed.indexOf('.');
    if (dot < 0) {
      return isIdentifierSlice(trimmed, 0, trimmed.length());
    }
    return isIdentifierSlice(trimmed, 0, dot)
        && isIdentifierSlice(trimmed, dot + 1, trimmed.length());
  }

  /**
   * Validates that {@code identifier} is a valid single SQL identifier ({@code
   * [A-Za-z_][A-Za-z0-9_]*}), returning the trimmed identifier or throwing {@link
   * IllegalArgumentException}.
   */
  public static String validateIdentifier(@Nullable String identifier, String parameterName) {
    if (identifier == null || identifier.isBlank()) {
      throw new IllegalArgumentException(parameterName + " must not be null or blank");
    }
    String trimmed = identifier.trim();
    if (!isIdentifierSlice(trimmed, 0, trimmed.length())) {
      throw new IllegalArgumentException(
          parameterName + " must match [A-Za-z_][A-Za-z0-9_]*, got: " + identifier);
    }
    return trimmed;
  }

  /**
   * Validates that {@code tableName} is a valid unqualified or schema-qualified SQL table name,
   * returning the trimmed table name or throwing {@link IllegalArgumentException}.
   */
  public static String validateTableName(@Nullable String tableName, String parameterName) {
    if (tableName == null || tableName.isBlank()) {
      throw new IllegalArgumentException(parameterName + " must not be null or blank");
    }
    String trimmed = tableName.trim();
    if (!isValidTableName(trimmed)) {
      throw new IllegalArgumentException(
          parameterName
              + " must match [A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)?, got: "
              + tableName);
    }
    return trimmed;
  }

  private static boolean isIdentifierSlice(String s, int start, int end) {
    if (start >= end || !isIdentifierStart(s.charAt(start))) {
      return false;
    }
    for (int i = start + 1; i < end; i++) {
      if (!isIdentifierPart(s.charAt(i))) {
        return false;
      }
    }
    return true;
  }

  private static boolean isIdentifierStart(char c) {
    return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_';
  }

  private static boolean isIdentifierPart(char c) {
    return isIdentifierStart(c) || (c >= '0' && c <= '9');
  }
}
