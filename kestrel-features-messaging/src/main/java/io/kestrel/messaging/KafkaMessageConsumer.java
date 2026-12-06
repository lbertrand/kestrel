package io.kestrel.messaging;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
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
import org.apache.kafka.common.errors.WakeupException;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.StringDeserializer;

/**
 * Virtual-thread-native Kafka consumer managing topic subscriptions, W3C {@link TraceContext}
 * propagation, explicit offset commits, and graceful shutdown drain.
 */
public final class KafkaMessageConsumer implements LifecycleComponent, AutoCloseable {

  private static final System.Logger LOGGER =
      System.getLogger(KafkaMessageConsumer.class.getName());
  private static final Duration DEFAULT_CLOSE_TIMEOUT = Duration.ofSeconds(10);

  private final MessagingConfig config;
  private final List<Subscription> subscriptions;
  private final BiConsumer<Message, Throwable> errorHandler;
  private final BiFunction<String, String, Consumer<String, byte[]>> consumerFactory;
  private final AtomicBoolean running = new AtomicBoolean(false);
  private final AtomicBoolean healthy = new AtomicBoolean(true);
  private final AtomicLong processedCount = new AtomicLong(0L);
  private final ReentrantLock lifecycleLock = new ReentrantLock();
  private final CopyOnWriteArrayList<Consumer<String, byte[]>> activeConsumers =
      new CopyOnWriteArrayList<>();
  private final CopyOnWriteArrayList<Thread> workerThreads = new CopyOnWriteArrayList<>();

  private KafkaMessageConsumer(
      MessagingConfig config,
      List<Subscription> subscriptions,
      BiConsumer<Message, Throwable> errorHandler,
      BiFunction<String, String, Consumer<String, byte[]>> consumerFactory) {
    this.config = config;
    this.subscriptions = List.copyOf(subscriptions);
    this.errorHandler = errorHandler;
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
        builder.config, builder.subscriptions, builder.errorHandler, factory);
  }

  @Override
  public void start() {
    lifecycleLock.lock();
    try {
      if (!running.compareAndSet(false, true)) {
        return;
      }
      healthy.set(true);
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
    } finally {
      lifecycleLock.unlock();
    }
  }

  @Override
  public void stop(Duration timeout) {
    Objects.requireNonNull(timeout, "timeout must not be null");
    lifecycleLock.lock();
    try {
      running.set(false);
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
    try {
      consumer.subscribe(List.of(sub.topic()));
      while (running.get()) {
        ConsumerRecords<String, byte[]> records = consumer.poll(config.pollTimeout());
        if (records.isEmpty()) {
          continue;
        }
        for (ConsumerRecord<String, byte[]> record : records) {
          dispatchRecord(sub.handler(), toMessage(record));
        }
        committing = true;
        consumer.commitSync();
        committing = false;
      }
    } catch (WakeupException ignored) {
      if (committing) {
        try {
          consumer.commitSync();
        } catch (RuntimeException commitEx) {
          LOGGER.log(
              System.Logger.Level.WARNING, "Failed final offset commit on shutdown", commitEx);
        }
      }
    } catch (RuntimeException ex) {
      healthy.set(false);
      LOGGER.log(System.Logger.Level.ERROR, "Kafka consumer loop failed for {0}", sub.topic(), ex);
    } finally {
      try {
        consumer.close();
      } catch (RuntimeException ex) {
        LOGGER.log(System.Logger.Level.WARNING, "Failed to close Kafka consumer cleanly", ex);
      }
    }
  }

  private void dispatchRecord(MessageHandler handler, Message message) {
    TraceContext traceContext = resolveTraceContext(message);
    traceContext.run(
        () -> {
          try {
            handler.onMessage(message);
            processedCount.incrementAndGet();
          } catch (Throwable ex) {
            errorHandler.accept(message, ex);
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
    Optional<String> traceparent = message.header("traceparent");
    if (traceparent.isPresent()) {
      Optional<TraceContext> parsed = TraceContext.fromTraceparent(traceparent.get());
      if (parsed.isPresent()) {
        return parsed.get();
      }
    }
    Optional<String> traceId = message.header("x-trace-id");
    if (traceId.isPresent()) {
      Optional<TraceContext> parsed = TraceContext.fromTraceId(traceId.get());
      if (parsed.isPresent()) {
        return parsed.get();
      }
    }
    return TraceContext.create();
  }

  private record Subscription(
      String topic, String groupId, int concurrency, MessageHandler handler) {}

  /** Fluent builder for {@link KafkaMessageConsumer}. */
  public static final class Builder {

    private final MessagingConfig config;
    private final List<Subscription> subscriptions = new ArrayList<>();
    private BiConsumer<Message, Throwable> errorHandler =
        (msg, err) ->
            LOGGER.log(
                System.Logger.Level.ERROR,
                "Failed to handle Kafka message on topic {0}",
                msg.topic(),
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
      return new KafkaMessageConsumer(config, subscriptions, errorHandler, factory);
    }
  }
}
