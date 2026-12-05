package io.kestrel.messaging;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import io.kestrel.observability.HealthCheck;
import io.kestrel.observability.HealthResult;

import org.jspecify.annotations.Nullable;

/**
 * {@link HealthCheck} probe reporting liveness for a {@link MessagePublisher} and/or {@link
 * KafkaMessageConsumer}.
 */
public final class MessagingHealthCheck implements HealthCheck {

  private final @Nullable MessagePublisher publisher;
  private final @Nullable KafkaMessageConsumer consumer;

  private MessagingHealthCheck(
      @Nullable MessagePublisher publisher, @Nullable KafkaMessageConsumer consumer) {
    this.publisher = publisher;
    this.consumer = consumer;
  }

  /** Creates a {@link MessagingHealthCheck} monitoring {@code publisher}. */
  public static MessagingHealthCheck of(MessagePublisher publisher) {
    return new MessagingHealthCheck(
        Objects.requireNonNull(publisher, "publisher must not be null"), null);
  }

  /** Creates a {@link MessagingHealthCheck} monitoring {@code consumer}. */
  public static MessagingHealthCheck of(KafkaMessageConsumer consumer) {
    return new MessagingHealthCheck(
        null, Objects.requireNonNull(consumer, "consumer must not be null"));
  }

  /**
   * Creates a {@link MessagingHealthCheck} monitoring both {@code publisher} and {@code consumer}.
   */
  public static MessagingHealthCheck of(MessagePublisher publisher, KafkaMessageConsumer consumer) {
    return new MessagingHealthCheck(
        Objects.requireNonNull(publisher, "publisher must not be null"),
        Objects.requireNonNull(consumer, "consumer must not be null"));
  }

  @Override
  public HealthResult check() {
    boolean pubHealthy = publisher == null || publisher.isHealthy();
    boolean conHealthy = consumer == null || consumer.isHealthy();
    Map<String, Object> details = new LinkedHashMap<>();
    if (publisher != null) {
      details.put("publisherHealthy", pubHealthy);
    }
    if (consumer != null) {
      details.put("consumerHealthy", conHealthy);
      details.put("processedCount", consumer.processedCount());
    }
    return (pubHealthy && conHealthy) ? HealthResult.up(details) : HealthResult.down(details);
  }
}
