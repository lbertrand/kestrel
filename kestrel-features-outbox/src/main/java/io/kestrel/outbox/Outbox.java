package io.kestrel.outbox;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Objects;

import io.kestrel.jdbc.Database;
import io.kestrel.jdbc.DatabaseException;
import io.kestrel.media.MediaWriter;

/**
 * Zero-reflection transactional outbox writer backed by {@link Database}.
 *
 * <p>Calling {@link #append} or {@link #appendJson} inside {@link Database#inTransaction}
 * automatically participates in the active Java 25 {@link ScopedValue} ambient transaction so
 * domain writes and outbox records commit or roll back atomically.
 */
public final class Outbox {

  private final Database database;
  private final String tableName;
  private final Clock clock;
  private final String insertSql;

  private Outbox(Builder builder) {
    this.database = builder.database;
    this.tableName = OutboxSchema.validateTableName(builder.tableName);
    this.clock = builder.clock;
    this.insertSql =
        "INSERT INTO "
            + tableName
            + " (event_type, aggregate_type, aggregate_id, payload, status, attempts, "
            + "next_attempt_at_millis, last_error, created_at_millis) "
            + "VALUES (?, ?, ?, ?, ?, 0, ?, NULL, ?)";
    if (builder.autoCreateTable) {
      OutboxSchema.createTable(database, tableName);
    }
  }

  /**
   * Creates an {@link Outbox} using the default {@code kestrel_outbox} table name.
   *
   * @param database Backing {@link Database}.
   * @return Configured {@link Outbox}.
   */
  public static Outbox create(Database database) {
    return builder(database).build();
  }

  /**
   * Creates a new {@link Outbox} builder backed by {@code database}.
   *
   * @param database Backing {@link Database}.
   * @return A new builder.
   */
  public static Builder builder(Database database) {
    return new Builder(database);
  }

  /**
   * Persists a raw string payload into the outbox table, joining any active ambient transaction.
   *
   * @param eventType Logical event type (e.g., {@code "order.created"}).
   * @param aggregateType Aggregate domain type (e.g., {@code "Order"}).
   * @param aggregateId Aggregate identifier.
   * @param payload Serialized event payload.
   * @return Generated outbox event ID.
   */
  public long append(String eventType, String aggregateType, String aggregateId, String payload) {
    String normalizedEventType = requireNonBlank(eventType, "eventType");
    String normalizedAggregateType = requireNonBlank(aggregateType, "aggregateType");
    String normalizedAggregateId = requireNonBlank(aggregateId, "aggregateId");
    Objects.requireNonNull(payload, "payload must not be null");
    long nowMillis = clock.millis();
    return database
        .insertAndReturnKey(
            insertSql,
            normalizedEventType,
            normalizedAggregateType,
            normalizedAggregateId,
            payload,
            OutboxEvent.Status.PENDING.name(),
            nowMillis,
            nowMillis)
        .orElseThrow(
            () ->
                new DatabaseException(
                    "Outbox insert into '" + tableName + "' did not return a generated ID"));
  }

  /**
   * Serializes {@code payload} using {@code writer} and persists it into the outbox table, joining
   * any active ambient transaction.
   *
   * @param eventType Logical event type.
   * @param aggregateType Aggregate domain type.
   * @param aggregateId Aggregate identifier.
   * @param payload Typed event payload.
   * @param writer Zero-reflection {@link MediaWriter}.
   * @param <T> Payload type.
   * @return Generated outbox event ID.
   */
  public <T> long appendJson(
      String eventType,
      String aggregateType,
      String aggregateId,
      T payload,
      MediaWriter<T> writer) {
    Objects.requireNonNull(payload, "payload must not be null");
    Objects.requireNonNull(writer, "writer must not be null");
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    writer.write(payload, out);
    return append(eventType, aggregateType, aggregateId, out.toString(StandardCharsets.UTF_8));
  }

  /** Returns the configured outbox table name. */
  public String tableName() {
    return tableName;
  }

  private static String requireNonBlank(String value, String name) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(name + " must not be null or blank");
    }
    return value.trim();
  }

  /** Fluent builder for {@link Outbox}. */
  public static final class Builder {

    private final Database database;
    private String tableName = OutboxSchema.DEFAULT_TABLE_NAME;
    private boolean autoCreateTable = true;
    private Clock clock = Clock.systemUTC();

    private Builder(Database database) {
      this.database = Objects.requireNonNull(database, "database must not be null");
    }

    /** Sets the outbox table name (default {@code "kestrel_outbox"}). */
    public Builder tableName(String tableName) {
      this.tableName = OutboxSchema.validateTableName(tableName);
      return this;
    }

    /** Enables or disables automatic {@code CREATE TABLE IF NOT EXISTS} on build. */
    public Builder autoCreateTable(boolean autoCreateTable) {
      this.autoCreateTable = autoCreateTable;
      return this;
    }

    /** Sets the {@link Clock} used for event timestamps (primarily for testing). */
    public Builder clock(Clock clock) {
      this.clock = Objects.requireNonNull(clock, "clock must not be null");
      return this;
    }

    /** Builds the {@link Outbox}. */
    public Outbox build() {
      return new Outbox(this);
    }
  }
}
