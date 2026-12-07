package io.kestrel.messaging;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

import io.kestrel.LifecycleComponent;
import io.kestrel.TraceContext;

import org.jspecify.annotations.Nullable;

/**
 * Thread-safe in-memory {@link MessagePublisher} and {@link LifecycleComponent} subscription bus
 * for local development and tests without an external broker.
 */
public final class InMemoryMessageBus implements MessagePublisher, LifecycleComponent {

  private static final System.Logger LOGGER = System.getLogger(InMemoryMessageBus.class.getName());
  private static final int DEFAULT_MAX_HISTORY = 1_000;

  private record SubscriptionEntry(MessageHandler handler, @Nullable Semaphore permit) {}

  private final boolean async;
  private final int maxHistory;
  private final AtomicBoolean closed = new AtomicBoolean(false);
  private final ArrayDeque<Message> publishedMessages = new ArrayDeque<>();
  private final ReentrantLock historyLock = new ReentrantLock();
  private final ConcurrentHashMap<String, CopyOnWriteArrayList<SubscriptionEntry>> subscribers =
      new ConcurrentHashMap<>();
  private final Set<Thread> activeAsyncThreads = ConcurrentHashMap.newKeySet();
  private final ReentrantLock drainLock = new ReentrantLock();
  private final Condition drainedCondition = drainLock.newCondition();

  private InMemoryMessageBus(boolean async, int maxHistory) {
    if (maxHistory < 0) {
      throw new IllegalArgumentException("maxHistory must be >= 0");
    }
    this.async = async;
    this.maxHistory = maxHistory;
  }

  /** Creates a synchronous {@link InMemoryMessageBus} delivering directly on the caller thread. */
  public static InMemoryMessageBus create() {
    return new InMemoryMessageBus(false, DEFAULT_MAX_HISTORY);
  }

  /** Creates a synchronous {@link InMemoryMessageBus} retaining up to {@code maxHistory} items. */
  public static InMemoryMessageBus create(int maxHistory) {
    return new InMemoryMessageBus(false, maxHistory);
  }

  /**
   * Creates an asynchronous {@link InMemoryMessageBus} dispatching each handler on a virtual
   * thread.
   */
  public static InMemoryMessageBus async() {
    return new InMemoryMessageBus(true, DEFAULT_MAX_HISTORY);
  }

  /**
   * Creates an asynchronous {@link InMemoryMessageBus} retaining up to {@code maxHistory} items.
   */
  public static InMemoryMessageBus async(int maxHistory) {
    return new InMemoryMessageBus(true, maxHistory);
  }

  /** Subscribes {@code handler} to {@code topic}. */
  public InMemoryMessageBus subscribe(String topic, MessageHandler handler) {
    String normalized = validateTopic(topic);
    Objects.requireNonNull(handler, "handler must not be null");
    subscribers
        .computeIfAbsent(normalized, ignored -> new CopyOnWriteArrayList<>())
        .add(new SubscriptionEntry(handler, null));
    return this;
  }

  /** Subscribes {@code handler} to {@code topic} with concurrency cap in async mode. */
  public InMemoryMessageBus subscribe(
      String topic, String groupId, int concurrency, MessageHandler handler) {
    if (groupId == null || groupId.isBlank()) {
      throw new IllegalArgumentException("groupId must not be null or blank");
    }
    if (concurrency <= 0) {
      throw new IllegalArgumentException("concurrency must be > 0, got: " + concurrency);
    }
    String normalized = validateTopic(topic);
    Objects.requireNonNull(handler, "handler must not be null");
    Semaphore permit = async ? new Semaphore(concurrency) : null;
    subscribers
        .computeIfAbsent(normalized, ignored -> new CopyOnWriteArrayList<>())
        .add(new SubscriptionEntry(handler, permit));
    return this;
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
    recordHistory(message);

    List<SubscriptionEntry> entries = subscribers.get(normalized);
    if (entries == null || entries.isEmpty()) {
      return;
    }
    if (async) {
      for (SubscriptionEntry entry : entries) {
        dispatchAsync(normalized, entry, message, traceContext);
      }
      return;
    }
    MessagingException firstFailure = null;
    for (SubscriptionEntry entry : entries) {
      try {
        invokeHandler(entry.handler(), message, traceContext);
      } catch (MessagingException failure) {
        if (firstFailure == null) {
          firstFailure = failure;
        } else {
          firstFailure.addSuppressed(failure);
        }
      }
    }
    if (firstFailure != null) {
      throw firstFailure;
    }
  }

  private void recordHistory(Message message) {
    if (maxHistory == 0) {
      return;
    }
    historyLock.lock();
    try {
      while (publishedMessages.size() >= maxHistory) {
        publishedMessages.removeFirst();
      }
      publishedMessages.addLast(message);
    } finally {
      historyLock.unlock();
    }
  }

  private void dispatchAsync(
      String topic, SubscriptionEntry entry, Message message, TraceContext traceContext) {
    Thread thread =
        Thread.ofVirtual()
            .name("kestrel-bus-" + topic)
            .unstarted(
                () -> {
                  try {
                    invokeAsyncWithPermit(entry, message, traceContext);
                  } finally {
                    activeAsyncThreads.remove(Thread.currentThread());
                    signalIfDrained();
                  }
                });
    drainLock.lock();
    try {
      if (closed.get()) {
        return;
      }
      activeAsyncThreads.add(thread);
      try {
        thread.start();
      } catch (Throwable startFailure) {
        activeAsyncThreads.remove(thread);
        signalIfDrained();
        throw startFailure;
      }
    } finally {
      drainLock.unlock();
    }
  }

  private static void invokeAsyncWithPermit(
      SubscriptionEntry entry, Message message, TraceContext traceContext) {
    Semaphore permit = entry.permit();
    if (permit != null) {
      try {
        permit.acquire();
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        return;
      }
    }
    try {
      invokeHandler(entry.handler(), message, traceContext);
    } catch (RuntimeException ex) {
      LOGGER.log(
          System.Logger.Level.ERROR,
          "Async message handler failed for topic '" + message.topic() + "'",
          ex);
    } finally {
      if (permit != null) {
        permit.release();
      }
    }
  }

  /** Returns an immutable snapshot of all published messages across all topics. */
  public List<Message> published() {
    historyLock.lock();
    try {
      return List.copyOf(publishedMessages);
    } finally {
      historyLock.unlock();
    }
  }

  /** Returns an immutable snapshot of all published messages for {@code topic}. */
  public List<Message> published(String topic) {
    String normalized = validateTopic(topic);
    historyLock.lock();
    try {
      List<Message> matching = new ArrayList<>();
      for (Message m : publishedMessages) {
        if (m.topic().equals(normalized)) {
          matching.add(m);
        }
      }
      return List.copyOf(matching);
    } finally {
      historyLock.unlock();
    }
  }

  /** Clears the recorded published message history. */
  public void clear() {
    historyLock.lock();
    try {
      publishedMessages.clear();
    } finally {
      historyLock.unlock();
    }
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
    Objects.requireNonNull(timeout, "timeout must not be null");
    drainLock.lock();
    try {
      closed.set(true);
    } finally {
      drainLock.unlock();
    }
    awaitAsyncThreads(timeout);
  }

  @Override
  public void close() {
    stop(Duration.ofSeconds(5));
  }

  private void signalIfDrained() {
    if (activeAsyncThreads.isEmpty()) {
      drainLock.lock();
      try {
        drainedCondition.signalAll();
      } finally {
        drainLock.unlock();
      }
    }
  }

  private void awaitAsyncThreads(Duration timeout) {
    if (activeAsyncThreads.isEmpty()) {
      return;
    }
    long deadlineNanos = System.nanoTime() + Math.max(0L, timeout.toNanos());
    drainLock.lock();
    try {
      while (!activeAsyncThreads.isEmpty()) {
        long remaining = deadlineNanos - System.nanoTime();
        if (remaining <= 0L) {
          for (Thread t : activeAsyncThreads) {
            t.interrupt();
          }
          return;
        }
        if (!drainedCondition.await(remaining, TimeUnit.NANOSECONDS)
            && !activeAsyncThreads.isEmpty()) {
          for (Thread t : activeAsyncThreads) {
            t.interrupt();
          }
          return;
        }
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      for (Thread t : activeAsyncThreads) {
        t.interrupt();
      }
    } finally {
      drainLock.unlock();
    }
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
    TraceContext.injectIfPresent(name -> findHeaderIgnoreCase(headers, name) != null, headers::put);
    Optional<TraceContext> current = TraceContext.current();
    if (current.isPresent()) {
      return current.get();
    }
    return TraceContext.fromHeaders(name -> findHeaderIgnoreCase(headers, name));
  }

  private static @Nullable String findHeaderIgnoreCase(Map<String, String> headers, String name) {
    String exact = headers.get(name);
    if (exact != null) {
      return exact;
    }
    for (Map.Entry<String, String> entry : headers.entrySet()) {
      if (name.equalsIgnoreCase(entry.getKey())) {
        return entry.getValue();
      }
    }
    return null;
  }

  private static String validateTopic(String topic) {
    if (topic == null || topic.isBlank()) {
      throw new IllegalArgumentException("topic must not be null or blank");
    }
    return topic.trim();
  }
}
