package io.kestrel.messaging;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

import io.kestrel.outbox.OutboxDispatcher;
import io.kestrel.outbox.OutboxEvent;

/**
 * Bridges Phase 38's {@link OutboxDispatcher} SPI directly to any {@link MessagePublisher} without
 * runtime reflection.
 */
public final class OutboxMessageBridge {

  private OutboxMessageBridge() {}

  /**
   * Creates an {@link OutboxDispatcher} publishing each {@link OutboxEvent} to a topic matching
   * {@link OutboxEvent#eventType()} with {@link OutboxEvent#aggregateId()} as key.
   */
  public static OutboxDispatcher toDispatcher(MessagePublisher publisher) {
    return toDispatcher(publisher, OutboxEvent::eventType);
  }

  /**
   * Creates an {@link OutboxDispatcher} publishing each {@link OutboxEvent} to the topic returned
   * by {@code topicResolver}.
   */
  public static OutboxDispatcher toDispatcher(
      MessagePublisher publisher, Function<OutboxEvent, String> topicResolver) {
    Objects.requireNonNull(publisher, "publisher must not be null");
    Objects.requireNonNull(topicResolver, "topicResolver must not be null");
    return event -> {
      String topic = Objects.requireNonNull(topicResolver.apply(event), "resolved topic is null");
      Map<String, String> headers =
          Map.of(
              "event-id", Long.toString(event.id()),
              "event-type", event.eventType(),
              "aggregate-type", event.aggregateType(),
              "aggregate-id", event.aggregateId(),
              "content-type", "application/json");
      publisher.publish(
          topic, event.aggregateId(), event.payload().getBytes(StandardCharsets.UTF_8), headers);
    };
  }
}
