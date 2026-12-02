package io.kestrel.aot.features.jdbc;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.kestrel.jdbc.Migration;
import io.kestrel.jdbc.MigrationException;

import org.jspecify.annotations.Nullable;

/** Compile-time SQL migration filename, location, table name, and content validator/parser. */
final class MigrationFileParser {

  private static final Pattern FILE_NAME_PATTERN = Pattern.compile("^V([0-9]+)__(.+)\\.sql$");
  private static final Pattern VALID_TABLE_NAME =
      Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)?$");

  private MigrationFileParser() {}

  static boolean isValidTableName(String tableName) {
    if (tableName.isBlank()) {
      return false;
    }
    return VALID_TABLE_NAME.matcher(tableName.trim()).matches();
  }

  static @Nullable String normalizeLocation(String location) {
    String trimmed = location.trim();
    while (trimmed.startsWith("/")) {
      trimmed = trimmed.substring(1);
    }
    while (trimmed.endsWith("/")) {
      trimmed = trimmed.substring(0, trimmed.length() - 1);
    }
    if (trimmed.isEmpty() || trimmed.contains("..")) {
      return null;
    }
    return trimmed;
  }

  static ParseResult parseFile(Path file) {
    String fileName = file.getFileName().toString();
    Matcher matcher = FILE_NAME_PATTERN.matcher(fileName);
    if (!matcher.matches()) {
      return ParseResult.error(
          "Invalid migration filename '" + fileName + "': expected V<version>__<description>.sql");
    }
    int version;
    try {
      version = Integer.parseInt(matcher.group(1));
    } catch (NumberFormatException e) {
      return ParseResult.error("Invalid migration version in '" + fileName + "'");
    }
    if (version < 1) {
      return ParseResult.error(
          "Migration version must be >= 1 in '" + fileName + "', found V" + version);
    }
    String description = matcher.group(2).replace('_', ' ').trim();
    if (description.isEmpty()) {
      return ParseResult.error("Migration description must not be blank in '" + fileName + "'");
    }
    String sql;
    try {
      sql = Files.readString(file, StandardCharsets.UTF_8);
    } catch (IOException e) {
      return ParseResult.error(
          "Failed to read migration file '" + fileName + "': " + e.getMessage());
    }
    try {
      Migration migration = Migration.of(version, description, sql);
      return ParseResult.ok(new ParsedMigration(migration, fileName));
    } catch (MigrationException e) {
      return ParseResult.error("Invalid SQL in migration '" + fileName + "': " + e.getMessage());
    }
  }

  record ParsedMigration(Migration migration, String fileName) {}

  record ParseResult(@Nullable ParsedMigration parsed, @Nullable String errorMessage) {
    static ParseResult ok(ParsedMigration parsed) {
      return new ParseResult(parsed, null);
    }

    static ParseResult error(String message) {
      return new ParseResult(null, message);
    }
  }
}
