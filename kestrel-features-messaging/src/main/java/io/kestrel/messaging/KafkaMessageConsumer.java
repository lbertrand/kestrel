package io.kestrel.messaging;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;

import io.kestrel.LifecycleComponent;
import io.kestrel.TraceContext;

import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.errors.RetriableException;
import org.apache.kafka.common.errors.WakeupException;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.StringDeserializer;

/**
 * Virtual-thread-native Kafka consumer managing topic subscriptions, W3C {@link TraceContext}
 * propagation, explicit offset commits, and graceful shutdown drain.
 */
public final class KafkaMessageConsumer implements LifecycleComponent, AutoCloseable {

  /** Strategy when a {@link MessageHandler} throws an uncaught exception. */
  public enum FailurePolicy {
    /** Invoke {@code errorHandler}, commit the batch, and continue polling. */
    COMMIT_AND_CONTINUE,
    /** Invoke {@code errorHandler}, mark unhealthy, and stop without committing the batch. */
    STOP_CONSUMER
  }

  private static final System.Logger LOGGER =
      System.getLogger(KafkaMessageConsumer.class.getName());
  private static final Duration DEFAULT_CLOSE_TIMEOUT = Duration.ofSeconds(10);
  private static final long INITIAL_RETRY_BACKOFF_MILLIS = 100L;
  private static final long MAX_RETRY_BACKOFF_MILLIS = 5_000L;

  private final MessagingConfig config;
  private final List<Subscription> subscriptions;
  private final BiConsumer<Message, Throwable> errorHandler;
  private final FailurePolicy failurePolicy;
  private final BiFunction<String, String, Consumer<String, byte[]>> consumerFactory;
  private final AtomicBoolean running = new AtomicBoolean(false);
  private final AtomicBoolean healthy = new AtomicBoolean(true);
  private final AtomicLong processedCount = new AtomicLong(0L);
  private final ReentrantLock lifecycleLock = new ReentrantLock();
  private final ReentrantLock stopSignalLock = new ReentrantLock();
  private final Condition stopSignal = stopSignalLock.newCondition();
  private final AtomicLong closeTimeoutMillis = new AtomicLong(DEFAULT_CLOSE_TIMEOUT.toMillis());
  private final CopyOnWriteArrayList<Consumer<String, byte[]>> activeConsumers =
      new CopyOnWriteArrayList<>();
  private final CopyOnWriteArrayList<Thread> workerThreads = new CopyOnWriteArrayList<>();

  private KafkaMessageConsumer(
      MessagingConfig config,
      List<Subscription> subscriptions,
      BiConsumer<Message, Throwable> errorHandler,
      FailurePolicy failurePolicy,
      BiFunction<String, String, Consumer<String, byte[]>> consumerFactory) {
    this.config = config;
    this.subscriptions = List.copyOf(subscriptions);
    this.errorHandler = errorHandler;
    this.failurePolicy = failurePolicy;
    this.consumerFactory = consumerFactory;
  }

  /** Creates a new {@link Builder} configured with {@code config}. */
  public static Builder builder(MessagingConfig config) {
    return new Builder(config);
  }

  static KafkaMessageConsumer createWithFactory(
      Builder builder, Function<String, Consumer<String, byte[]>> factory) {
    return createWithFactory(builder, (groupId, suffix) -> factory.apply(groupId));
  }

  static KafkaMessageConsumer createWithFactory(
      Builder builder, BiFunction<String, String, Consumer<String, byte[]>> factory) {
    if (builder.subscriptions.isEmpty()) {
      throw new IllegalStateException("At least one topic subscription is required");
    }
    return new KafkaMessageConsumer(
        builder.config,
        builder.subscriptions,
        builder.errorHandler,
        builder.failurePolicy,
        factory);
  }

  @Override
  public void start() {
    lifecycleLock.lock();
    try {
      if (!running.compareAndSet(false, true)) {
        return;
      }
      healthy.set(true);
      try {
        for (Subscription sub : subscriptions) {
          for (int i = 0; i < sub.concurrency(); i++) {
            String suffix = sub.topic() + "-" + i;
            Consumer<String, byte[]> consumer = consumerFactory.apply(sub.groupId(), suffix);
            activeConsumers.add(consumer);
            Thread worker =
                Thread.ofVirtual()
                    .name("kestrel-kafka-" + suffix)
                    .start(() -> runPollLoop(sub, consumer));
            workerThreads.add(worker);
          }
        }
      } catch (Throwable failure) {
        cleanupPartialStart();
        throw failure;
      }
    } finally {
      lifecycleLock.unlock();
    }
  }

  private void cleanupPartialStart() {
    running.set(false);
    for (Consumer<String, byte[]> consumer : activeConsumers) {
      try {
        consumer.wakeup();
      } catch (RuntimeException ignored) {
        // Best-effort wakeup on partial startup cleanup.
      }
    }
    for (Thread worker : workerThreads) {
      worker.interrupt();
      try {
        worker.join(Duration.ofSeconds(1));
      } catch (InterruptedException ignored) {
        Thread.currentThread().interrupt();
      }
    }
    if (workerThreads.size() < activeConsumers.size()) {
      for (int i = workerThreads.size(); i < activeConsumers.size(); i++) {
        try {
          activeConsumers.get(i).close();
        } catch (RuntimeException ignored) {
          // Best-effort close for consumers whose worker thread never started.
        }
      }
    }
    activeConsumers.clear();
    workerThreads.clear();
  }

  @Override
  public void stop(Duration timeout) {
    Objects.requireNonNull(timeout, "timeout must not be null");
    lifecycleLock.lock();
    try {
      running.set(false);
      closeTimeoutMillis.set(Math.max(1L, timeout.toMillis()));
      stopSignalLock.lock();
      try {
        stopSignal.signalAll();
      } finally {
        stopSignalLock.unlock();
      }
      for (Consumer<String, byte[]> consumer : activeConsumers) {
        consumer.wakeup();
      }
      long deadlineNanos = System.nanoTime() + Math.max(1L, timeout.toNanos());
      for (Thread worker : workerThreads) {
        long remainingMillis = Math.max(1L, (deadlineNanos - System.nanoTime()) / 1_000_000L);
        try {
          if (!worker.join(Duration.ofMillis(remainingMillis))) {
            worker.interrupt();
          }
        } catch (InterruptedException ex) {
          Thread.currentThread().interrupt();
          worker.interrupt();
        }
      }
      activeConsumers.clear();
      workerThreads.clear();
    } finally {
      lifecycleLock.unlock();
    }
  }

  @Override
  public void close() {
    stop(DEFAULT_CLOSE_TIMEOUT);
  }

  /** Returns {@code true} if no fatal consumer loop errors have occurred. */
  public boolean isHealthy() {
    return healthy.get();
  }

  /** Returns total records processed across all subscription loops. */
  public long processedCount() {
    return processedCount.get();
  }

  private void runPollLoop(Subscription sub, Consumer<String, byte[]> consumer) {
    boolean committing = false;
    long backoffMillis = INITIAL_RETRY_BACKOFF_MILLIS;
    try {
      consumer.subscribe(List.of(sub.topic()));
      while (running.get()) {
        try {
          ConsumerRecords<String, byte[]> records = consumer.poll(config.pollTimeout());
          backoffMillis = INITIAL_RETRY_BACKOFF_MILLIS;
          if (records.isEmpty()) {
            continue;
          }
          if (!processBatch(sub.handler(), records)) {
            return;
          }
          if (!running.get()) {
            break;
          }
          committing = true;
          consumer.commitSync();
          committing = false;
        } catch (RetriableException retryEx) {
          committing = false;
          backoffMillis = sleepRetryBackoff(sub.topic(), backoffMillis, retryEx);
        }
      }
    } catch (WakeupException ignored) {
      commitOnWakeup(consumer, committing);
    } catch (RuntimeException ex) {
      healthy.set(false);
      LOGGER.log(System.Logger.Level.ERROR, "Kafka consumer loop failed for " + sub.topic(), ex);
    } finally {
      closeQuietly(consumer, closeTimeoutMillis.get());
    }
  }

  private static void commitOnWakeup(Consumer<String, byte[]> consumer, boolean committing) {
    if (!committing) {
      return;
    }
    try {
      consumer.commitSync();
    } catch (RuntimeException commitEx) {
      LOGGER.log(System.Logger.Level.WARNING, "Failed final offset commit on shutdown", commitEx);
    }
  }

  private static void closeQuietly(Consumer<String, byte[]> consumer, long timeoutMillis) {
    Thread.interrupted();
    try {
      consumer.close(Duration.ofMillis(Math.max(1L, timeoutMillis)));
    } catch (RuntimeException ex) {
      LOGGER.log(System.Logger.Level.WARNING, "Failed to close Kafka consumer cleanly", ex);
    }
  }

  private boolean processBatch(MessageHandler handler, ConsumerRecords<String, byte[]> records) {
    for (ConsumerRecord<String, byte[]> record : records) {
      if (!running.get()) {
        return false;
      }
      if (!dispatchRecord(handler, toMessage(record))) {
        return false;
      }
    }
    return true;
  }

  private long sleepRetryBackoff(String topic, long backoffMillis, RetriableException ex) {
    LOGGER.log(
        System.Logger.Level.WARNING,
        "Retriable Kafka error for topic " + topic + "; backing off " + backoffMillis + "ms",
        ex);
    long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(backoffMillis);
    stopSignalLock.lock();
    try {
      while (running.get()) {
        long remainingNanos = deadlineNanos - System.nanoTime();
        if (remainingNanos <= 0L) {
          break;
        }
        stopSignal.awaitNanos(remainingNanos);
      }
    } catch (InterruptedException ie) {
      Thread.currentThread().interrupt();
    } finally {
      stopSignalLock.unlock();
    }
    return Math.min(MAX_RETRY_BACKOFF_MILLIS, backoffMillis * 2L);
  }

  private boolean dispatchRecord(MessageHandler handler, Message message) {
    TraceContext traceContext = resolveTraceContext(message);
    return traceContext.call(
        () -> {
          try {
            handler.onMessage(message);
            processedCount.incrementAndGet();
            return true;
          } catch (Throwable ex) {
            errorHandler.accept(message, ex);
            if (failurePolicy == FailurePolicy.STOP_CONSUMER) {
              healthy.set(false);
              return false;
            }
            return true;
          }
        });
  }

  private static Message toMessage(ConsumerRecord<String, byte[]> record) {
    Map<String, String> headers = new LinkedHashMap<>();
    for (Header header : record.headers()) {
      byte[] value = header.value();
      if (value != null) {
        headers.put(header.key(), new String(value, StandardCharsets.UTF_8));
      }
    }
    byte[] payload = record.value() == null ? new byte[0] : record.value();
    Instant timestamp =
        record.timestamp() > 0 ? Instant.ofEpochMilli(record.timestamp()) : Instant.now();
    return new Message(record.topic(), record.key(), payload, headers, timestamp);
  }

  private static TraceContext resolveTraceContext(Message message) {
    return TraceContext.fromHeaders(name -> message.header(name).orElse(null));
  }

  private record Subscription(
      String topic, String groupId, int concurrency, MessageHandler handler) {}

  /** Fluent builder for {@link KafkaMessageConsumer}. */
  public static final class Builder {

    private final MessagingConfig config;
    private final List<Subscription> subscriptions = new ArrayList<>();
    private FailurePolicy failurePolicy = FailurePolicy.COMMIT_AND_CONTINUE;
    private BiConsumer<Message, Throwable> errorHandler =
        (msg, err) ->
            LOGGER.log(
                System.Logger.Level.ERROR,
                "Failed to handle Kafka message on topic " + msg.topic(),
                err);

    private Builder(MessagingConfig config) {
      this.config = Objects.requireNonNull(config, "config must not be null");
    }

    /** Subscribes {@code handler} to {@code topic} using the default group ID and concurrency 1. */
    public Builder subscribe(String topic, MessageHandler handler) {
      return subscribe(topic, config.defaultGroupId(), 1, handler);
    }

    /**
     * Subscribes {@code handler} to {@code topic} with explicit {@code groupId} and concurrency.
     */
    public Builder subscribe(
        String topic, String groupId, int concurrency, MessageHandler handler) {
      if (topic == null || topic.isBlank()) {
        throw new IllegalArgumentException("topic must not be null or blank");
      }
      if (groupId == null || groupId.isBlank()) {
        throw new IllegalArgumentException("groupId must not be null or blank");
      }
      if (concurrency <= 0) {
        throw new IllegalArgumentException("concurrency must be > 0, got: " + concurrency);
      }
      Objects.requireNonNull(handler, "handler must not be null");
      subscriptions.add(new Subscription(topic.trim(), groupId.trim(), concurrency, handler));
      return this;
    }

    /** Configures an exception callback invoked when a {@link MessageHandler} fails. */
    public Builder errorHandler(BiConsumer<Message, Throwable> errorHandler) {
      this.errorHandler = Objects.requireNonNull(errorHandler, "errorHandler must not be null");
      return this;
    }

    /** Configures the {@link FailurePolicy} applied when a {@link MessageHandler} throws. */
    public Builder failurePolicy(FailurePolicy failurePolicy) {
      this.failurePolicy = Objects.requireNonNull(failurePolicy, "failurePolicy must not be null");
      return this;
    }

    /** Builds the {@link KafkaMessageConsumer}. */
    public KafkaMessageConsumer build() {
      if (subscriptions.isEmpty()) {
        throw new IllegalStateException("At least one topic subscription is required");
      }
      BiFunction<String, String, Consumer<String, byte[]>> factory =
          (groupId, suffix) ->
              new KafkaConsumer<>(
                  config.toConsumerProperties(groupId, suffix),
                  new StringDeserializer(),
                  new ByteArrayDeserializer());
      return new KafkaMessageConsumer(config, subscriptions, errorHandler, failurePolicy, factory);
    }
  }
}
