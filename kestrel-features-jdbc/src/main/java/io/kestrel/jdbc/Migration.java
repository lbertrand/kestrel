package io.kestrel.jdbc;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

/**
 * Immutable definition of a single versioned SQL schema migration.
 *
 * @param version Strictly positive migration version number ({@code >= 1}).
 * @param description Human-readable migration description.
 * @param sql SQL script containing one or more executable statements.
 * @param checksum Lowercase hex SHA-256 digest of {@code sql} with normalized LF line endings.
 */
public record Migration(int version, String description, String sql, String checksum) {

  /** Compact constructor validating migration invariants. */
  public Migration {
    if (version < 1) {
      throw new MigrationException("Migration version must be >= 1: " + version);
    }
    if (description == null || description.isBlank()) {
      throw new MigrationException("Migration description must not be blank for V" + version);
    }
    description = description.trim();
    if (sql == null || sql.isBlank() || SqlScriptSplitter.split(sql).isEmpty()) {
      throw new MigrationException(
          "Migration SQL must contain at least one statement for V" + version);
    }
    if (checksum == null || checksum.isBlank()) {
      throw new MigrationException("Migration checksum must not be blank for V" + version);
    }
  }

  /**
   * Creates a {@link Migration} and computes its deterministic SHA-256 checksum.
   *
   * @param version Strictly positive migration version ({@code >= 1}).
   * @param description Non-blank migration description.
   * @param sql Non-blank SQL script.
   * @return Validated {@link Migration}.
   */
  public static Migration of(int version, String description, String sql) {
    if (sql == null || sql.isBlank()) {
      throw new MigrationException("Migration SQL must not be blank for V" + version);
    }
    return new Migration(version, description, sql, checksum(sql));
  }

  /**
   * Loads a {@link Migration} from an explicit classpath resource path (without classpath
   * scanning).
   *
   * @param version Strictly positive migration version ({@code >= 1}).
   * @param description Non-blank migration description.
   * @param resourcePath Explicit classpath resource path.
   * @return Validated {@link Migration}.
   */
  public static Migration fromClasspath(int version, String description, String resourcePath) {
    if (resourcePath == null || resourcePath.isBlank()) {
      throw new MigrationException("Migration resourcePath must not be blank");
    }
    String normalized = resourcePath.startsWith("/") ? resourcePath.substring(1) : resourcePath;
    ClassLoader cl = Thread.currentThread().getContextClassLoader();
    if (cl == null) {
      cl = Migration.class.getClassLoader();
    }
    try (InputStream in = cl != null ? cl.getResourceAsStream(normalized) : null) {
      if (in == null) {
        throw new MigrationException("Migration resource not found on classpath: " + resourcePath);
      }
      String sql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
      return of(version, description, sql);
    } catch (IOException e) {
      throw new MigrationException(
          "Failed to read migration resource '" + resourcePath + "': " + e.getMessage(), e);
    }
  }

  /**
   * Computes the deterministic lowercase hex SHA-256 checksum of a SQL script after normalizing
   * {@code \r\n} and {@code \r} line endings to {@code \n}.
   *
   * @param sql SQL script text.
   * @return 64-character lowercase hex SHA-256 digest.
   */
  public static String checksum(String sql) {
    Objects.requireNonNull(sql, "sql must not be null");
    String normalized = sql.replace("\r\n", "\n").replace("\r", "\n");
    try {
      MessageDigest md = MessageDigest.getInstance("SHA-256");
      byte[] digest = md.digest(normalized.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 algorithm unavailable", e);
    }
  }
}
