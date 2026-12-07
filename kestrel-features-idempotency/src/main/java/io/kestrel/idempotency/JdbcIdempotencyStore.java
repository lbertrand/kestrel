package io.kestrel.idempotency;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import io.kestrel.jdbc.Database;
import io.kestrel.jdbc.DatabaseException;
import io.kestrel.jdbc.Row;
import io.kestrel.jdbc.SqlIdentifiers;

/**
 * JDBC-backed {@link IdempotencyStore} persisting keys and captured responses in a relational table
 * via {@link Database}, suitable for multi-instance deployments.
 */
public final class JdbcIdempotencyStore implements IdempotencyStore {

  private static final String DEFAULT_TABLE = "kestrel_idempotency_keys";

  private final Database database;
  private final String tableName;
  private final Clock clock;
  private final String deleteExpiredSql;
  private final String insertSql;
  private final String selectSql;
  private final String completeSql;
  private final String abandonSql;

  private JdbcIdempotencyStore(Builder builder) {
    this.database = builder.database;
    this.tableName = builder.tableName;
    this.clock = builder.clock;
    this.deleteExpiredSql =
        "DELETE FROM " + tableName + " WHERE idempotency_key = ? AND expires_at_millis <= ?";
    this.insertSql =
        "INSERT INTO "
            + tableName
            + " (idempotency_key, request_hash, state, response_status, response_headers,"
            + " response_body, expires_at_millis) VALUES (?, ?, ?, ?, ?, ?, ?)";
    this.selectSql =
        "SELECT idempotency_key, request_hash, state, response_status, response_headers,"
            + " response_body, expires_at_millis FROM "
            + tableName
            + " WHERE idempotency_key = ?";
    this.completeSql =
        "UPDATE "
            + tableName
            + " SET state = ?, response_status = ?, response_headers = ?, response_body = ?,"
            + " expires_at_millis = ? WHERE idempotency_key = ? AND state = 'IN_PROGRESS'";
    this.abandonSql =
        "DELETE FROM " + tableName + " WHERE idempotency_key = ? AND state = 'IN_PROGRESS'";
    if (builder.createTableIfMissing) {
      createTable();
    }
  }

  /**
   * Creates a {@link JdbcIdempotencyStore} backed by {@code database} using default settings.
   *
   * @param database Kestrel JDBC database facade.
   * @return Configured {@link JdbcIdempotencyStore}.
   */
  public static JdbcIdempotencyStore create(Database database) {
    return builder(database).build();
  }

  /**
   * Creates a new {@link JdbcIdempotencyStore} builder.
   *
   * @param database Kestrel JDBC database facade.
   * @return A new builder.
   */
  public static Builder builder(Database database) {
    return new Builder(database);
  }

  @Override
  public ClaimResult claim(String key, String requestHash, Duration ttl) {
    Objects.requireNonNull(key, "key must not be null");
    Objects.requireNonNull(requestHash, "requestHash must not be null");
    validateTtl(ttl);
    String normalizedKey = key.trim();
    if (normalizedKey.isEmpty()) {
      throw new IllegalArgumentException("key must not be blank");
    }

    long nowMillis = clock.millis();
    long expiresAtMillis = nowMillis + ttl.toMillis();
    DatabaseException lastConflict = null;
    for (int attempt = 0; attempt < 3; attempt++) {
      database.writer().update(deleteExpiredSql, normalizedKey, nowMillis);
      try {
        insertInProgress(normalizedKey, requestHash, expiresAtMillis);
        return ClaimResult.acquired();
      } catch (DatabaseException insertConflict) {
        if (!isIntegrityViolation(insertConflict)) {
          throw insertConflict;
        }
        lastConflict = insertConflict;
        ClaimResult resolved = resolveConflict(normalizedKey, requestHash, nowMillis);
        if (resolved != null) {
          return resolved;
        }
      }
    }
    throw Objects.requireNonNull(lastConflict);
  }

  private @org.jspecify.annotations.Nullable ClaimResult resolveConflict(
      String normalizedKey, String requestHash, long nowMillis) {
    Optional<IdempotencyRecord> existing =
        database.writer().queryOne(selectSql, JdbcIdempotencyStore::mapRow, normalizedKey);
    if (existing.isEmpty()) {
      return null;
    }
    IdempotencyRecord record = existing.get();
    if (!Instant.ofEpochMilli(nowMillis).isBefore(record.expiresAt())) {
      return null;
    }
    if (!record.requestHash().equals(requestHash)) {
      return ClaimResult.hashMismatch();
    }
    if (record.state() == IdempotencyRecord.State.IN_PROGRESS) {
      return ClaimResult.inProgress();
    }
    return ClaimResult.replay(record);
  }

  private void insertInProgress(String normalizedKey, String requestHash, long expiresAtMillis) {
    database
        .writer()
        .update(
            insertSql,
            normalizedKey,
            requestHash,
            IdempotencyRecord.State.IN_PROGRESS.name(),
            0,
            "",
            "",
            expiresAtMillis);
  }

  private static boolean isIntegrityViolation(DatabaseException ex) {
    String sqlState = ex.sqlState();
    return sqlState != null && sqlState.startsWith("23");
  }

  @Override
  public void complete(
      String key, int status, Map<String, String> headers, byte[] body, Duration ttl) {
    completeInternal(key, null, status, headers, body, ttl);
  }

  @Override
  public void complete(
      String key,
      String requestHash,
      int status,
      Map<String, String> headers,
      byte[] body,
      Duration ttl) {
    Objects.requireNonNull(requestHash, "requestHash must not be null");
    completeInternal(key, requestHash, status, headers, body, ttl);
  }

  private void completeInternal(
      String key,
      @org.jspecify.annotations.Nullable String expectedHash,
      int status,
      Map<String, String> headers,
      byte[] body,
      Duration ttl) {
    Objects.requireNonNull(key, "key must not be null");
    Objects.requireNonNull(headers, "headers must not be null");
    Objects.requireNonNull(body, "body must not be null");
    validateTtl(ttl);
    String normalizedKey = key.trim();
    long expiresAtMillis = clock.millis() + ttl.toMillis();
    String encodedHeaders = encodeHeaders(headers);
    String encodedBody = Base64.getEncoder().encodeToString(body);
    if (expectedHash == null) {
      database
          .writer()
          .update(
              completeSql,
              IdempotencyRecord.State.COMPLETED.name(),
              status,
              encodedHeaders,
              encodedBody,
              expiresAtMillis,
              normalizedKey);
    } else {
      database
          .writer()
          .update(
              completeSql + " AND request_hash = ?",
              IdempotencyRecord.State.COMPLETED.name(),
              status,
              encodedHeaders,
              encodedBody,
              expiresAtMillis,
              normalizedKey,
              expectedHash);
    }
  }

  @Override
  public void abandon(String key) {
    Objects.requireNonNull(key, "key must not be null");
    database.writer().update(abandonSql, key.trim());
  }

  @Override
  public void abandon(String key, String requestHash) {
    Objects.requireNonNull(key, "key must not be null");
    Objects.requireNonNull(requestHash, "requestHash must not be null");
    database.writer().update(abandonSql + " AND request_hash = ?", key.trim(), requestHash);
  }

  /** Deletes all expired idempotency records and returns the number of removed rows. */
  public int deleteExpired() {
    return database
        .writer()
        .update("DELETE FROM " + tableName + " WHERE expires_at_millis <= ?", clock.millis());
  }

  /** Returns the configured table name. */
  public String tableName() {
    return tableName;
  }

  private void createTable() {
    database
        .writer()
        .execute(
            "CREATE TABLE IF NOT EXISTS "
                + tableName
                + " ("
                + "idempotency_key VARCHAR(255) PRIMARY KEY, "
                + "request_hash VARCHAR(128) NOT NULL, "
                + "state VARCHAR(32) NOT NULL, "
                + "response_status INT NOT NULL, "
                + "response_headers TEXT NOT NULL, "
                + "response_body TEXT NOT NULL, "
                + "expires_at_millis BIGINT NOT NULL"
                + ")");
    database
        .writer()
        .execute(
            "CREATE INDEX IF NOT EXISTS idx_"
                + tableName
                + "_expires_at ON "
                + tableName
                + " (expires_at_millis)");
  }

  private static IdempotencyRecord mapRow(Row row) {
    String key = Objects.requireNonNull(row.getString("idempotency_key"));
    String requestHash = Objects.requireNonNull(row.getString("request_hash"));
    String stateRaw = Objects.requireNonNull(row.getString("state"));
    int status = row.getInt("response_status");
    String headersRaw = Objects.requireNonNull(row.getString("response_headers"));
    String bodyRaw = Objects.requireNonNull(row.getString("response_body"));
    long expiresAtMillis = row.getLong("expires_at_millis");
    byte[] body = bodyRaw.isEmpty() ? new byte[0] : Base64.getDecoder().decode(bodyRaw);
    return new IdempotencyRecord(
        key,
        requestHash,
        IdempotencyRecord.State.valueOf(stateRaw),
        status,
        decodeHeaders(headersRaw),
        body,
        Instant.ofEpochMilli(expiresAtMillis));
  }

  private static String encodeHeaders(Map<String, String> headers) {
    if (headers.isEmpty()) {
      return "";
    }
    StringBuilder sb = new StringBuilder();
    for (Map.Entry<String, String> entry : headers.entrySet()) {
      if (sb.length() > 0) {
        sb.append('\n');
      }
      sb.append(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8))
          .append('=')
          .append(URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8));
    }
    return sb.toString();
  }

  private static Map<String, String> decodeHeaders(String raw) {
    if (raw.isEmpty()) {
      return Map.of();
    }
    Map<String, String> result = new LinkedHashMap<>();
    for (String line : raw.split("\n", -1)) {
      int eq = line.indexOf('=');
      if (eq > 0) {
        String name = URLDecoder.decode(line.substring(0, eq), StandardCharsets.UTF_8);
        String value = URLDecoder.decode(line.substring(eq + 1), StandardCharsets.UTF_8);
        result.put(name, value);
      }
    }
    return result;
  }

  private static void validateTtl(Duration ttl) {
    Objects.requireNonNull(ttl, "ttl must not be null");
    if (ttl.isZero() || ttl.isNegative() || ttl.toMillis() < 1L) {
      throw new IllegalArgumentException("ttl must be >= 1ms");
    }
  }

  /** Fluent builder for {@link JdbcIdempotencyStore}. */
  public static final class Builder {

    private final Database database;
    private String tableName = DEFAULT_TABLE;
    private Clock clock = Clock.systemUTC();
    private boolean createTableIfMissing = true;

    private Builder(Database database) {
      this.database = Objects.requireNonNull(database, "database must not be null");
    }

    /** Sets the backing SQL table name (alphanumeric and underscore only). */
    public Builder tableName(String tableName) {
      this.tableName = SqlIdentifiers.validateIdentifier(tableName, "tableName");
      return this;
    }

    /** Sets the {@link Clock} used for TTL expiration. */
    public Builder clock(Clock clock) {
      this.clock = Objects.requireNonNull(clock, "clock must not be null");
      return this;
    }

    /** Controls whether {@code CREATE TABLE IF NOT EXISTS} runs during construction. */
    public Builder createTableIfMissing(boolean createTableIfMissing) {
      this.createTableIfMissing = createTableIfMissing;
      return this;
    }

    /** Builds the configured {@link JdbcIdempotencyStore}. */
    public JdbcIdempotencyStore build() {
      return new JdbcIdempotencyStore(this);
    }
  }
}
