package io.kestrel.messaging;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import io.kestrel.LifecycleComponent;
import io.kestrel.TraceContext;

import org.jspecify.annotations.Nullable;

/**
 * Thread-safe in-memory {@link MessagePublisher} and {@link LifecycleComponent} subscription bus
 * for local development and tests without an external broker.
 */
public final class InMemoryMessageBus implements MessagePublisher, LifecycleComponent {

  private final boolean async;
  private final AtomicBoolean closed = new AtomicBoolean(false);
  private final CopyOnWriteArrayList<Message> publishedMessages = new CopyOnWriteArrayList<>();
  private final ConcurrentHashMap<String, CopyOnWriteArrayList<MessageHandler>> subscribers =
      new ConcurrentHashMap<>();

  private InMemoryMessageBus(boolean async) {
    this.async = async;
  }

  /** Creates a synchronous {@link InMemoryMessageBus} delivering directly on the caller thread. */
  public static InMemoryMessageBus create() {
    return new InMemoryMessageBus(false);
  }

  /**
   * Creates an asynchronous {@link InMemoryMessageBus} dispatching each handler on a virtual
   * thread.
   */
  public static InMemoryMessageBus async() {
    return new InMemoryMessageBus(true);
  }

  /** Subscribes {@code handler} to {@code topic}. */
  public InMemoryMessageBus subscribe(String topic, MessageHandler handler) {
    String normalized = validateTopic(topic);
    Objects.requireNonNull(handler, "handler must not be null");
    subscribers.computeIfAbsent(normalized, ignored -> new CopyOnWriteArrayList<>()).add(handler);
    return this;
  }

  /** Subscribes {@code handler} to {@code topic} (group/concurrency accepted for AOT parity). */
  public InMemoryMessageBus subscribe(
      String topic, String groupId, int concurrency, MessageHandler handler) {
    if (groupId == null || groupId.isBlank()) {
      throw new IllegalArgumentException("groupId must not be null or blank");
    }
    if (concurrency <= 0) {
      throw new IllegalArgumentException("concurrency must be > 0, got: " + concurrency);
    }
    return subscribe(topic, handler);
  }

  @Override
  public void publish(
      String topic, @Nullable String key, byte[] payload, Map<String, String> headers) {
    if (closed.get()) {
      throw new MessagingException("InMemoryMessageBus is closed");
    }
    String normalized = validateTopic(topic);
    Objects.requireNonNull(payload, "payload must not be null");
    Objects.requireNonNull(headers, "headers must not be null");

    Map<String, String> enriched = new LinkedHashMap<>(headers);
    TraceContext traceContext = resolveOrInjectTrace(enriched);
    Message message = new Message(normalized, key, payload, enriched, Instant.now());
    publishedMessages.add(message);

    List<MessageHandler> handlers = subscribers.get(normalized);
    if (handlers == null || handlers.isEmpty()) {
      return;
    }
    for (MessageHandler handler : handlers) {
      if (async) {
        Thread.ofVirtual()
            .name("kestrel-bus-" + normalized)
            .start(() -> invokeHandler(handler, message, traceContext));
      } else {
        invokeHandler(handler, message, traceContext);
      }
    }
  }

  /** Returns an immutable snapshot of all published messages across all topics. */
  public List<Message> published() {
    return List.copyOf(publishedMessages);
  }

  /** Returns an immutable snapshot of all published messages for {@code topic}. */
  public List<Message> published(String topic) {
    String normalized = validateTopic(topic);
    return publishedMessages.stream().filter(m -> m.topic().equals(normalized)).toList();
  }

  /** Clears the recorded published message history. */
  public void clear() {
    publishedMessages.clear();
  }

  @Override
  public boolean isHealthy() {
    return !closed.get();
  }

  @Override
  public void start() {
    closed.set(false);
  }

  @Override
  public void stop(Duration timeout) {
    closed.set(true);
  }

  @Override
  public void close() {
    closed.set(true);
  }

  private static void invokeHandler(
      MessageHandler handler, Message message, TraceContext traceContext) {
    traceContext.run(
        () -> {
          try {
            handler.onMessage(message);
          } catch (Exception ex) {
            throw new MessagingException(
                "Message handler failed for topic '" + message.topic() + "'", ex);
          }
        });
  }

  private static TraceContext resolveOrInjectTrace(Map<String, String> headers) {
    Optional<TraceContext> current = TraceContext.current();
    if (current.isPresent()) {
      headers.putIfAbsent("traceparent", current.get().toTraceparent());
      return current.get();
    }
    String rawTraceparent = headers.get("traceparent");
    if (rawTraceparent != null) {
      Optional<TraceContext> parsed = TraceContext.fromTraceparent(rawTraceparent);
      if (parsed.isPresent()) {
        return parsed.get();
      }
    }
    return TraceContext.create();
  }

  private static String validateTopic(String topic) {
    if (topic == null || topic.isBlank()) {
      throw new IllegalArgumentException("topic must not be null or blank");
    }
    return topic.trim();
  }
}
