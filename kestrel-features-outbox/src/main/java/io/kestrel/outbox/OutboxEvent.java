package io.kestrel.outbox;

import java.time.Instant;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

/**
 * Immutable record representing a persisted transactional outbox event.
 *
 * @param id Database primary key.
 * @param eventType Logical event type (e.g., {@code "order.created"}).
 * @param aggregateType Aggregate domain type (e.g., {@code "Order"}).
 * @param aggregateId Aggregate identifier.
 * @param payload Serialized event payload (typically JSON).
 * @param status Delivery lifecycle status.
 * @param attempts Number of failed delivery attempts so far.
 * @param nextAttemptAt Instant after which the event is eligible for relay dispatch.
 * @param lastError Last failure message, if any.
 * @param createdAt Creation timestamp.
 */
public record OutboxEvent(
    long id,
    String eventType,
    String aggregateType,
    String aggregateId,
    String payload,
    Status status,
    int attempts,
    Instant nextAttemptAt,
    @Nullable String lastError,
    Instant createdAt) {

  /** Delivery lifecycle state of an outbox event. */
  public enum Status {
    PENDING,
    PUBLISHED,
    DEAD_LETTER
  }

  public OutboxEvent {
    if (id < 0) {
      throw new IllegalArgumentException("id must be >= 0");
    }
    if (eventType == null || eventType.isBlank()) {
      throw new IllegalArgumentException("eventType must not be null or blank");
    }
    if (aggregateType == null || aggregateType.isBlank()) {
      throw new IllegalArgumentException("aggregateType must not be null or blank");
    }
    if (aggregateId == null || aggregateId.isBlank()) {
      throw new IllegalArgumentException("aggregateId must not be null or blank");
    }
    Objects.requireNonNull(payload, "payload must not be null");
    Objects.requireNonNull(status, "status must not be null");
    if (attempts < 0) {
      throw new IllegalArgumentException("attempts must be >= 0");
    }
    Objects.requireNonNull(nextAttemptAt, "nextAttemptAt must not be null");
    Objects.requireNonNull(createdAt, "createdAt must not be null");
    eventType = eventType.trim();
    aggregateType = aggregateType.trim();
    aggregateId = aggregateId.trim();
  }
}
