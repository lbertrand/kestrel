package io.kestrel.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import io.kestrel.TraceContext;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.MockConsumer;
import org.apache.kafka.clients.consumer.OffsetResetStrategy;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.RetriableException;
import org.apache.kafka.common.errors.WakeupException;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class MessagingMutationCoverageTest {

  @Test
  void messageEqualityHashCodeAndConfigTimeoutBoundsWork() {
    Instant now = Instant.parse("2026-06-01T12:00:00Z");
    byte[] payload = "abc".getBytes(StandardCharsets.UTF_8);
    Message m1 = new Message("orders", "k1", payload, Map.of("h", "v"), now);
    Message m2 = new Message("orders", "k1", payload.clone(), Map.of("h", "v"), now);
    assertThat(m1.equals(m1)).isTrue();
    assertThat(m1).isEqualTo(m2);
    int expectedHash =
        31 * Objects.hash(m1.topic(), m1.key(), m1.headers(), m1.timestamp())
            + Arrays.hashCode(m1.payload());
    assertThat(m1.hashCode()).isEqualTo(expectedHash);

    MessagingConfig minCfg =
        MessagingConfig.builder("localhost:9092")
            .pollTimeout(Duration.ofMillis(1))
            .sendTimeout(Duration.ofMillis(1))
            .build();
    assertThat(minCfg.pollTimeout()).isEqualTo(Duration.ofMillis(1));
    assertThat(minCfg.sendTimeout()).isEqualTo(Duration.ofMillis(1));
    assertThatThrownBy(
            () -> MessagingConfig.builder("localhost:9092").pollTimeout(Duration.ofNanos(999_999L)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> MessagingConfig.builder("localhost:9092").sendTimeout(Duration.ofNanos(999_999L)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void inMemoryBusReleasesLocksAcrossThreadsAndHandlesAsyncDrainAndTimeout() throws Exception {
    try (InMemoryMessageBus bus = InMemoryMessageBus.create(2)) {
      bus.publishText("t1", null, "1", Map.of());
      bus.publishText("t1", null, "2", Map.of());
      bus.publishText("t1", null, "3", Map.of());

      // Cross-thread calls verify ReentrantLock.unlock() on historyLock
      AtomicReference<List<Message>> crossAll = new AtomicReference<>();
      AtomicReference<List<Message>> crossTopic = new AtomicReference<>();
      Thread t1 = Thread.ofVirtual().start(() -> crossAll.set(bus.published()));
      t1.join(2_000);
      Thread t2 = Thread.ofVirtual().start(() -> crossTopic.set(bus.published("t1")));
      t2.join(2_000);
      assertThat(crossAll.get()).hasSize(2);
      assertThat(crossTopic.get()).hasSize(2);

      Thread tClear = Thread.ofVirtual().start(bus::clear);
      tClear.join(2_000);
      assertThat(bus.published()).isEmpty();
    }

    // Async drain timeout interrupts blocked virtual thread and releases drainLock
    InMemoryMessageBus timeoutBus = InMemoryMessageBus.async();
    CountDownLatch entered = new CountDownLatch(1);
    CountDownLatch interrupted = new CountDownLatch(1);
    timeoutBus.subscribe(
        "slow",
        "g",
        1,
        msg -> {
          entered.countDown();
          try {
            Thread.sleep(5_000);
          } catch (InterruptedException ex) {
            interrupted.countDown();
            Thread.currentThread().interrupt();
          }
        });
    timeoutBus.publishText("slow", null, "go", Map.of());
    assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
    timeoutBus.stop(Duration.ofMillis(20));
    assertThat(interrupted.await(2, TimeUnit.SECONDS)).isTrue();
    Thread crossStop = Thread.ofVirtual().start(() -> timeoutBus.stop(Duration.ofMillis(10)));
    crossStop.join(2_000);
    assertThat(crossStop.isAlive()).isFalse();
  }

  @Test
  void kafkaPublisherCloseIdempotencyAndConsumerLifecycleEdgeCases() throws Exception {
    MockProducer<String, byte[]> mockProducer =
        new MockProducer<>(true, null, new StringSerializer(), new ByteArraySerializer());
    KafkaMessagePublisher pub = new KafkaMessagePublisher(mockProducer, Duration.ofSeconds(1));
    TraceContext.create()
        .run(
            () ->
                pub.publishText(
                    "orders",
                    "k",
                    "v",
                    Map.of(
                        "traceparent", "00-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa-bbbbbbbbbbbbbbbb-01")));
    assertThat(mockProducer.history()).hasSize(1);
    pub.close();
    pub.close();
    assertThat(pub.isHealthy()).isFalse();

    // Partial start cleanup when second consumer factory call throws
    MessagingConfig cfg = MessagingConfig.builder("localhost:9092").defaultGroupId("g1").build();
    AtomicInteger created = new AtomicInteger();
    AtomicReference<MockConsumer<String, byte[]>> firstConsumer = new AtomicReference<>();
    KafkaMessageConsumer partial =
        KafkaMessageConsumer.createWithFactory(
            KafkaMessageConsumer.builder(cfg).subscribe("orders", "g1", 2, msg -> {}),
            group -> {
              if (created.incrementAndGet() == 1) {
                MockConsumer<String, byte[]> c = new MockConsumer<>(OffsetResetStrategy.EARLIEST);
                firstConsumer.set(c);
                return c;
              }
              throw new IllegalStateException("factory boom");
            });
    assertThatThrownBy(partial::start).isInstanceOf(IllegalStateException.class);
    assertThat(firstConsumer.get()).isNotNull();

    // STOP_CONSUMER on handler error marks unhealthy and closes consumer
    TopicPartition tp = new TopicPartition("orders", 0);
    MockConsumer<String, byte[]> stopConsumer = new MockConsumer<>(OffsetResetStrategy.EARLIEST);
    stopConsumer.updateBeginningOffsets(Map.of(tp, 0L));
    RecordHeaders headers = new RecordHeaders();
    headers.add("x-null", null);
    headers.add("x-ok", "yes".getBytes(StandardCharsets.UTF_8));
    stopConsumer.schedulePollTask(
        () -> {
          stopConsumer.rebalance(List.of(tp));
          stopConsumer.addRecord(
              new ConsumerRecord<>(
                  "orders",
                  0,
                  0L,
                  0L,
                  org.apache.kafka.common.record.TimestampType.NO_TIMESTAMP_TYPE,
                  0,
                  0,
                  "k",
                  null,
                  headers,
                  java.util.Optional.empty()));
        });

    MockConsumer<String, byte[]> stopConsumer2 = new MockConsumer<>(OffsetResetStrategy.EARLIEST);
    stopConsumer2.updateBeginningOffsets(Map.of(tp, 0L));
    var factoryCalls = new AtomicInteger();
    CountDownLatch errorCalled = new CountDownLatch(1);
    KafkaMessageConsumer failing =
        KafkaMessageConsumer.createWithFactory(
            KafkaMessageConsumer.builder(cfg)
                .failurePolicy(KafkaMessageConsumer.FailurePolicy.STOP_CONSUMER)
                .errorHandler((msg, err) -> errorCalled.countDown())
                .subscribe(
                    "orders",
                    msg -> {
                      assertThat(msg.payload()).isEmpty();
                      assertThat(msg.header("x-ok")).contains("yes");
                      throw new IllegalStateException("handler fail");
                    }),
            group -> factoryCalls.getAndIncrement() == 0 ? stopConsumer : stopConsumer2);
    failing.start();
    assertThat(errorCalled.await(2, TimeUnit.SECONDS)).isTrue();
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
    while (failing.isHealthy() && System.nanoTime() < deadline) {
      Thread.sleep(5);
    }
    assertThat(failing.isHealthy()).isFalse();
    failing.stop(Duration.ofSeconds(1));
    failing.start();
    assertThat(failing.isHealthy()).isTrue();
    failing.close();
  }

  @Test
  void kafkaConsumerHandlesRetriableBackoffAndWakeupDuringCommit() throws Exception {
    MessagingConfig cfg =
        MessagingConfig.builder("localhost:9092")
            .defaultGroupId("g2")
            .pollTimeout(Duration.ofMillis(10))
            .build();
    TopicPartition tp = new TopicPartition("events", 0);
    AtomicBoolean commitWakeup = new AtomicBoolean();
    AtomicInteger commitCalls = new AtomicInteger();
    MockConsumer<String, byte[]> consumer =
        new MockConsumer<>(OffsetResetStrategy.EARLIEST) {
          @Override
          public synchronized void commitSync() {
            if (commitCalls.getAndIncrement() == 0) {
              schedulePollTask(
                  () ->
                      addRecord(
                          new ConsumerRecord<>(
                              "events", 0, 1L, "k2", "hi2".getBytes(StandardCharsets.UTF_8))));
              throw new RetriableException("transient") {};
            }
            commitWakeup.set(true);
            throw new WakeupException();
          }
        };
    consumer.updateBeginningOffsets(Map.of(tp, 0L));
    consumer.schedulePollTask(
        () -> {
          consumer.rebalance(List.of(tp));
          consumer.addRecord(
              new ConsumerRecord<>("events", 0, 0L, "k1", "hi".getBytes(StandardCharsets.UTF_8)));
        });

    CountDownLatch handled = new CountDownLatch(1);
    KafkaMessageConsumer retryConsumer =
        KafkaMessageConsumer.createWithFactory(
            KafkaMessageConsumer.builder(cfg).subscribe("events", msg -> handled.countDown()),
            group -> consumer);
    retryConsumer.start();
    assertThat(handled.await(2, TimeUnit.SECONDS)).isTrue();
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
    while (!commitWakeup.get() && System.nanoTime() < deadline) {
      Thread.sleep(5);
    }
    assertThat(commitWakeup.get()).isTrue();
    retryConsumer.stop(Duration.ofSeconds(1));
    assertThat(consumer.closed()).isTrue();
    assertThat(commitCalls.get()).isGreaterThanOrEqualTo(2);
  }

  @Test
  void asyncBusConcurrencySemaphoreFastDrainAndCommitAndContinueWork() throws Exception {
    // Async concurrency=1 enforces semaphore permit across concurrent virtual threads
    InMemoryMessageBus bus = InMemoryMessageBus.async();
    AtomicInteger active = new AtomicInteger();
    AtomicInteger maxActive = new AtomicInteger();
    CountDownLatch twoDone = new CountDownLatch(2);
    bus.subscribe(
        "q",
        "g",
        1,
        msg -> {
          int cur = active.incrementAndGet();
          maxActive.accumulateAndGet(cur, Math::max);
          try {
            Thread.sleep(25);
          } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
          } finally {
            active.decrementAndGet();
            twoDone.countDown();
          }
        });
    bus.publishText("q", null, "1", Map.of());
    bus.publishText("q", null, "2", Map.of());
    assertThat(twoDone.await(2, TimeUnit.SECONDS)).isTrue();
    assertThat(maxActive.get()).isEqualTo(1);
    long t0 = System.nanoTime();
    bus.close();
    assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0)).isLessThan(1_500L);
    assertThat(bus.isHealthy()).isFalse();
  }

  @Test
  void kafkaConsumerCommitAndContinuePreservesTimestampAndCrossThreadStop() throws Exception {
    MessagingConfig cfg =
        MessagingConfig.builder("localhost:9092")
            .defaultGroupId("g3")
            .pollTimeout(Duration.ofMillis(10))
            .build();
    TopicPartition tp = new TopicPartition("t-cont", 0);
    MockConsumer<String, byte[]> c = new MockConsumer<>(OffsetResetStrategy.EARLIEST);
    c.updateBeginningOffsets(Map.of(tp, 0L));
    long expectedTs = 1_700_000_000_000L;
    c.schedulePollTask(
        () -> {
          c.rebalance(List.of(tp));
          c.addRecord(
              new ConsumerRecord<>("t-cont", 0, 0L, "k1", "bad".getBytes(StandardCharsets.UTF_8)));
          c.addRecord(
              new ConsumerRecord<>(
                  "t-cont",
                  0,
                  1L,
                  expectedTs,
                  org.apache.kafka.common.record.TimestampType.CREATE_TIME,
                  0,
                  0,
                  "k2",
                  "good".getBytes(StandardCharsets.UTF_8),
                  new RecordHeaders(),
                  java.util.Optional.empty()));
        });
    AtomicReference<Message> okMsg = new AtomicReference<>();
    CountDownLatch okDone = new CountDownLatch(1);
    KafkaMessageConsumer cont =
        KafkaMessageConsumer.createWithFactory(
            KafkaMessageConsumer.builder(cfg)
                .failurePolicy(KafkaMessageConsumer.FailurePolicy.COMMIT_AND_CONTINUE)
                .errorHandler((m, e) -> {})
                .subscribe(
                    "t-cont",
                    m -> {
                      if ("bad".equals(m.payloadAsString())) {
                        throw new IllegalStateException("skip");
                      }
                      okMsg.set(m);
                      okDone.countDown();
                    }),
            g -> c);
    cont.start();
    assertThat(okDone.await(2, TimeUnit.SECONDS)).isTrue();
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
    while (cont.processedCount() == 0L && System.nanoTime() < deadline) {
      Thread.sleep(5);
    }
    assertThat(okMsg.get().timestamp().toEpochMilli()).isEqualTo(expectedTs);
    assertThat(cont.processedCount()).isEqualTo(1L);
    Thread stopThread = Thread.ofVirtual().start(() -> cont.stop(Duration.ofSeconds(1)));
    stopThread.join(2_000);
    assertThat(c.closed()).isTrue();
  }

  @Test
  void retryBackoffDoublesAndStopInterruptsBlockedHandler() throws Exception {
    MessagingConfig cfg =
        MessagingConfig.builder("localhost:9092")
            .defaultGroupId("g4")
            .pollTimeout(Duration.ofMillis(10))
            .build();
    TopicPartition tp = new TopicPartition("t-bo", 0);
    AtomicInteger polls = new AtomicInteger();
    AtomicInteger commits = new AtomicInteger();
    MockConsumer<String, byte[]> c =
        new MockConsumer<>(OffsetResetStrategy.EARLIEST) {
          @Override
          public synchronized void commitSync() {
            commits.incrementAndGet();
          }
        };
    c.updateBeginningOffsets(Map.of(tp, 0L));
    CountDownLatch twoRetriesDone = new CountDownLatch(1);
    c.schedulePollTask(
        () -> {
          c.rebalance(List.of(tp));
          throw new RetriableException("bo1") {};
        });
    long startMs = System.nanoTime();
    KafkaMessageConsumer boConsumer =
        KafkaMessageConsumer.createWithFactory(
            KafkaMessageConsumer.builder(cfg)
                .subscribe(
                    "t-bo",
                    msg -> {
                      if (polls.incrementAndGet() == 1) {
                        twoRetriesDone.countDown();
                        try {
                          Thread.sleep(5_000);
                        } catch (InterruptedException ex) {
                          Thread.currentThread().interrupt();
                        }
                      }
                    }),
            g -> c);
    c.schedulePollTask(
        () -> {
          throw new RetriableException("bo2") {};
        });
    c.schedulePollTask(() -> c.addRecord(new ConsumerRecord<>("t-bo", 0, 0L, "k", new byte[] {1})));
    boConsumer.start();
    assertThat(twoRetriesDone.await(5, TimeUnit.SECONDS)).isTrue();
    long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startMs);
    assertThat(elapsedMs).isGreaterThanOrEqualTo(250L);
    boConsumer.stop(Duration.ofMillis(25));
    long closeDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
    while (!c.closed() && System.nanoTime() < closeDeadline) {
      Thread.sleep(5);
    }
    assertThat(c.closed()).isTrue();
  }

  @Test
  void asyncBusStopInterruptsBlockedHandlerAndPreservesCallerInterrupt() throws Exception {
    InMemoryMessageBus bus = InMemoryMessageBus.async();
    var entered = new CountDownLatch(1);
    var interrupted = new CountDownLatch(1);
    bus.subscribe(
        "q-int",
        "g",
        1,
        msg -> {
          entered.countDown();
          try {
            Thread.sleep(5_000);
          } catch (InterruptedException ex) {
            interrupted.countDown();
            Thread.currentThread().interrupt();
          }
        });
    bus.publishText("q-int", null, "1", Map.of());
    assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
    bus.stop(Duration.ZERO);
    assertThat(interrupted.await(2, TimeUnit.SECONDS)).isTrue();

    InMemoryMessageBus bus2 = InMemoryMessageBus.async();
    var entered2 = new CountDownLatch(1);
    var interrupted2 = new CountDownLatch(1);
    var callerInterrupted = new AtomicBoolean();
    bus2.subscribe(
        "q-int2",
        "g",
        1,
        msg -> {
          entered2.countDown();
          try {
            Thread.sleep(5_000);
          } catch (InterruptedException ex) {
            interrupted2.countDown();
            Thread.currentThread().interrupt();
          }
        });
    bus2.publishText("q-int2", null, "1", Map.of());
    assertThat(entered2.await(2, TimeUnit.SECONDS)).isTrue();
    Thread stopCaller =
        Thread.ofVirtual()
            .start(
                () -> {
                  bus2.stop(Duration.ofSeconds(5));
                  callerInterrupted.set(Thread.currentThread().isInterrupted());
                });
    Thread.sleep(30);
    stopCaller.interrupt();
    stopCaller.join(2_000);
    assertThat(callerInterrupted.get()).isTrue();
    assertThat(interrupted2.await(2, TimeUnit.SECONDS)).isTrue();
  }
}
