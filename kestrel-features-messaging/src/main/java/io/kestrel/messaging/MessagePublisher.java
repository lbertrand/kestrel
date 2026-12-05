package io.kestrel.messaging;

import java.io.ByteArrayOutputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import io.kestrel.media.MediaWriter;

import org.jspecify.annotations.Nullable;

/**
 * Zero-reflection broker-agnostic message publisher SPI.
 *
 * <p>Implementations are thread-safe and safe to share across virtual threads.
 */
public interface MessagePublisher extends AutoCloseable {

  /** Publishes raw {@code payload} bytes with {@code headers} to {@code topic}. */
  void publish(String topic, @Nullable String key, byte[] payload, Map<String, String> headers);

  /** Publishes raw {@code payload} bytes with empty headers to {@code topic}. */
  default void publish(String topic, @Nullable String key, byte[] payload) {
    publish(topic, key, payload, Map.of());
  }

  /** Publishes UTF-8 {@code text} with {@code headers} to {@code topic}. */
  default void publishText(
      String topic, @Nullable String key, String text, Map<String, String> headers) {
    Objects.requireNonNull(text, "text must not be null");
    publish(topic, key, text.getBytes(java.nio.charset.StandardCharsets.UTF_8), headers);
  }

  /**
   * Serializes {@code payload} using {@code writer} without reflection and publishes to {@code
   * topic}.
   */
  default <T> void publishJson(
      String topic, @Nullable String key, T payload, MediaWriter<T> writer) {
    publishJson(topic, key, payload, writer, Map.of());
  }

  /**
   * Serializes {@code payload} using {@code writer} without reflection and publishes with {@code
   * headers} to {@code topic}.
   */
  default <T> void publishJson(
      String topic,
      @Nullable String key,
      T payload,
      MediaWriter<T> writer,
      Map<String, String> headers) {
    Objects.requireNonNull(payload, "payload must not be null");
    Objects.requireNonNull(writer, "writer must not be null");
    Objects.requireNonNull(headers, "headers must not be null");
    ByteArrayOutputStream out = new ByteArrayOutputStream(128);
    writer.write(payload, out);
    Map<String, String> enriched = new LinkedHashMap<>(headers);
    enriched.putIfAbsent("content-type", writer.contentType());
    publish(topic, key, out.toByteArray(), enriched);
  }

  /** Returns {@code true} if the underlying broker connection is healthy. */
  default boolean isHealthy() {
    return true;
  }

  @Override
  default void close() {}
}
