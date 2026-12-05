package io.kestrel.messaging;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

/**
 * Immutable broker message envelope.
 *
 * @param topic Target topic name.
 * @param key Optional partition key.
 * @param payload Raw message bytes (defensively copied).
 * @param headers Immutable string headers.
 * @param timestamp Event timestamp.
 */
@SuppressWarnings("ArrayRecordComponent")
public record Message(
    String topic,
    @Nullable String key,
    byte[] payload,
    Map<String, String> headers,
    Instant timestamp) {

  /** Validates fields and defensively copies mutable collections and byte arrays. */
  public Message {
    if (topic == null || topic.isBlank()) {
      throw new IllegalArgumentException("topic must not be null or blank");
    }
    topic = topic.trim();
    Objects.requireNonNull(payload, "payload must not be null");
    payload = payload.clone();
    Objects.requireNonNull(headers, "headers must not be null");
    headers = Map.copyOf(headers);
    Objects.requireNonNull(timestamp, "timestamp must not be null");
  }

  /** Creates a {@link Message} stamped with {@link Instant#now()}. */
  public static Message of(
      String topic, @Nullable String key, byte[] payload, Map<String, String> headers) {
    return new Message(topic, key, payload, headers, Instant.now());
  }

  /** Creates a UTF-8 text {@link Message} stamped with {@link Instant#now()}. */
  public static Message text(String topic, @Nullable String key, String text) {
    Objects.requireNonNull(text, "text must not be null");
    return of(topic, key, text.getBytes(StandardCharsets.UTF_8), Map.of());
  }

  @Override
  public byte[] payload() {
    return payload.clone();
  }

  /** Decodes {@link #payload()} as UTF-8 text. */
  public String payloadAsString() {
    return new String(payload, StandardCharsets.UTF_8);
  }

  /** Performs a case-insensitive header lookup for {@code name}. */
  public Optional<String> header(String name) {
    Objects.requireNonNull(name, "name must not be null");
    String direct = headers.get(name);
    if (direct != null) {
      return Optional.of(direct);
    }
    for (Map.Entry<String, String> entry : headers.entrySet()) {
      if (entry.getKey().equalsIgnoreCase(name)) {
        return Optional.of(entry.getValue());
      }
    }
    return Optional.empty();
  }

  @Override
  public boolean equals(@Nullable Object other) {
    if (this == other) {
      return true;
    }
    return other instanceof Message that
        && topic.equals(that.topic)
        && Objects.equals(key, that.key)
        && Arrays.equals(payload, that.payload)
        && headers.equals(that.headers)
        && timestamp.equals(that.timestamp);
  }

  @Override
  public int hashCode() {
    int result = Objects.hash(topic, key, headers, timestamp);
    return 31 * result + Arrays.hashCode(payload);
  }

  @Override
  public String toString() {
    return "Message[topic="
        + topic
        + ", key="
        + key
        + ", payloadBytes="
        + payload.length
        + ", headers="
        + headers
        + ", timestamp="
        + timestamp
        + "]";
  }
}
