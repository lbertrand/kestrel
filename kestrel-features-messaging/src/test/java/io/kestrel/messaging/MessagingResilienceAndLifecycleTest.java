package io.kestrel.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.MockConsumer;
import org.apache.kafka.clients.consumer.OffsetResetStrategy;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.TimeoutException;
import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class MessagingResilienceAndLifecycleTest {

  @Test
  void messagingConfigEnforcesAutoCommitFalseAndMinMillisecondTimeouts() {
    MessagingConfig cfg =
        MessagingConfig.builder("localhost:9092").property("enable.auto.commit", "true").build();
    assertThat(cfg.toConsumerProperties("g1", "0")).containsEntry("enable.auto.commit", "false");

    assertThatThrownBy(() -> MessagingConfig.builder("k:9092").pollTimeout(Duration.ofNanos(500)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> MessagingConfig.builder("k:9092").sendTimeout(Duration.ofNanos(500)))
        .isInstanceOf(IllegalArgumentException.class);

    KafkaMessageConsumer builtDefault =
        KafkaMessageConsumer.builder(cfg).subscribe("orders", msg -> {}).build();
    assertThat(builtDefault.isHealthy()).isTrue();
    builtDefault.close();
  }

  @Test
  void kafkaConsumerRecoversFromRetriablePollErrorAndSupportsStopConsumerPolicy() throws Exception {
    MockConsumer<String, byte[]> retriableConsumer =
        new MockConsumer<>(OffsetResetStrategy.EARLIEST);
    TopicPartition tp = new TopicPartition("orders", 0);
    CountDownLatch delivered = new CountDownLatch(1);
    retriableConsumer.schedulePollTask(
        () -> {
          retriableConsumer.rebalance(List.of(tp));
          retriableConsumer.updateBeginningOffsets(Map.of(tp, 0L));
          retriableConsumer.setPollException(new TimeoutException("transient poll timeout"));
        });
    retriableConsumer.schedulePollTask(
        () ->
            retriableConsumer.addRecord(
                new ConsumerRecord<>(
                    "orders", 0, 0L, "k1", "ok".getBytes(StandardCharsets.UTF_8))));

    MessagingConfig cfg =
        MessagingConfig.builder("localhost:9092").pollTimeout(Duration.ofMillis(10)).build();
    KafkaMessageConsumer.Builder builder =
        KafkaMessageConsumer.builder(cfg).subscribe("orders", msg -> delivered.countDown());
    try (KafkaMessageConsumer consumer =
        KafkaMessageConsumer.createWithFactory(builder, (g, s) -> retriableConsumer)) {
      consumer.start();
      assertThat(delivered.await(5, TimeUnit.SECONDS)).isTrue();
      long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
      while (consumer.processedCount() == 0L && System.nanoTime() < deadline) {
        Thread.sleep(5);
      }
      assertThat(consumer.isHealthy()).isTrue();
      assertThat(consumer.processedCount()).isEqualTo(1L);
    }

    // FailurePolicy.STOP_CONSUMER marks unhealthy and stops without committing offsets
    AtomicBoolean commitCalled = new AtomicBoolean();
    MockConsumer<String, byte[]> stopConsumer =
        new MockConsumer<>(OffsetResetStrategy.EARLIEST) {
          @Override
          public synchronized void commitSync() {
            commitCalled.set(true);
            super.commitSync();
          }
        };
    stopConsumer.schedulePollTask(
        () -> {
          stopConsumer.rebalance(List.of(tp));
          stopConsumer.updateBeginningOffsets(Map.of(tp, 0L));
          stopConsumer.addRecord(
              new ConsumerRecord<>("orders", 0, 0L, "k2", "bad".getBytes(StandardCharsets.UTF_8)));
        });
    CountDownLatch stoppedLatch = new CountDownLatch(1);
    KafkaMessageConsumer.Builder stopBuilder =
        KafkaMessageConsumer.builder(cfg)
            .failurePolicy(KafkaMessageConsumer.FailurePolicy.STOP_CONSUMER)
            .errorHandler((m, err) -> stoppedLatch.countDown())
            .subscribe(
                "orders",
                msg -> {
                  throw new IllegalStateException("handler boom");
                });
    try (KafkaMessageConsumer consumer =
        KafkaMessageConsumer.createWithFactory(stopBuilder, (g, s) -> stopConsumer)) {
      consumer.start();
      assertThat(stoppedLatch.await(5, TimeUnit.SECONDS)).isTrue();
      long deadline = System.currentTimeMillis() + 2000L;
      while (consumer.isHealthy() && System.currentTimeMillis() < deadline) {
        Thread.sleep(5);
      }
      assertThat(consumer.isHealthy()).isFalse();
      assertThat(commitCalled.get()).isFalse();
    }
  }

  @Test
  void kafkaConsumerCleansUpPartialStartFailure() {
    MockConsumer<String, byte[]> firstConsumer = new MockConsumer<>(OffsetResetStrategy.EARLIEST);
    AtomicInteger created = new AtomicInteger();
    MessagingConfig cfg =
        MessagingConfig.builder("localhost:9092").pollTimeout(Duration.ofMillis(10)).build();
    KafkaMessageConsumer.Builder builder =
        KafkaMessageConsumer.builder(cfg).subscribe("t1", "g1", 2, msg -> {});
    KafkaMessageConsumer consumer =
        KafkaMessageConsumer.createWithFactory(
            builder,
            (g, s) -> {
              if (created.incrementAndGet() == 1) {
                return firstConsumer;
              }
              throw new IllegalStateException("factory failure");
            });
    assertThatThrownBy(consumer::start).isInstanceOf(IllegalStateException.class);
    long deadline = System.currentTimeMillis() + 2000L;
    while (!firstConsumer.closed() && System.currentTimeMillis() < deadline) {
      Thread.onSpinWait();
    }
    assertThat(firstConsumer.closed()).isTrue();
  }

  @Test
  void inMemoryBusIsolatesSubscriberExceptionsAndDrainsAsyncCleanly() {
    InMemoryMessageBus syncBus = InMemoryMessageBus.create();
    AtomicInteger thirdInvoked = new AtomicInteger();
    syncBus.subscribe(
        "events",
        msg -> {
          throw new IllegalStateException("first failed");
        });
    syncBus.subscribe(
        "events",
        msg -> {
          throw new IllegalStateException("second failed");
        });
    syncBus.subscribe("events", msg -> thirdInvoked.incrementAndGet());

    assertThatThrownBy(() -> syncBus.publishText("events", "k", "payload", Map.of()))
        .isInstanceOf(MessagingException.class)
        .satisfies(ex -> assertThat(ex.getSuppressed()).hasSize(1));
    assertThat(thirdInvoked.get()).isEqualTo(1);
    syncBus.close();

    InMemoryMessageBus asyncBus = InMemoryMessageBus.async();
    AtomicInteger completed = new AtomicInteger();
    asyncBus.subscribe("events", msg -> completed.incrementAndGet());
    asyncBus.publishText("events", "k", "payload", Map.of());
    asyncBus.stop(Duration.ofSeconds(2));
    assertThat(completed.get()).isEqualTo(1);
    assertThat(asyncBus.published("events")).hasSize(1);
    asyncBus.clear();
    assertThat(asyncBus.published("events")).isEmpty();

    asyncBus.start();
    asyncBus.subscribe(
        "slow",
        msg -> {
          try {
            Thread.sleep(500);
          } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
          }
        });
    asyncBus.publishText("slow", "k", "payload", Map.of());
    asyncBus.stop(Duration.ofMillis(10));
    assertThat(asyncBus.isHealthy()).isFalse();
  }

  @Test
  void kafkaPublisherValidatesStateTopicAndWrapsSendFailures() {
    var mockProducer =
        new org.apache.kafka.clients.producer.MockProducer<String, byte[]>(
            false,
            null,
            new org.apache.kafka.common.serialization.StringSerializer(),
            new org.apache.kafka.common.serialization.ByteArraySerializer());
    var publisher = new KafkaMessagePublisher(mockProducer, Duration.ofSeconds(1));
    assertThat(publisher.isHealthy()).isTrue();
    assertThatThrownBy(() -> publisher.publish(" ", "k", new byte[0], Map.of()))
        .isInstanceOf(IllegalArgumentException.class);
    var future =
        java.util.concurrent.Executors.newSingleThreadExecutor()
            .submit(() -> publisher.publish("orders", "k", new byte[] {1}, Map.of("x", "1")));
    while (mockProducer.history().isEmpty()) {
      Thread.onSpinWait();
    }
    mockProducer.errorNext(new RuntimeException("broker down"));
    assertThatThrownBy(future::get).hasCauseInstanceOf(MessagingException.class);
    publisher.close();
    assertThat(publisher.isHealthy()).isFalse();
    assertThatThrownBy(() -> publisher.publish("orders", "k", new byte[0], Map.of()))
        .isInstanceOf(MessagingException.class);
  }

  @Test
  void consumerStopWakesImmediatelyFromRetryBackoffSleep() throws Exception {
    var mock =
        new org.apache.kafka.clients.consumer.MockConsumer<String, byte[]>(
            org.apache.kafka.clients.consumer.OffsetResetStrategy.EARLIEST);
    var inBackoff = new java.util.concurrent.CountDownLatch(1);
    KafkaMessageConsumer consumer =
        KafkaMessageConsumer.createWithFactory(
            KafkaMessageConsumer.builder(
                    MessagingConfig.builder("localhost:9092").defaultGroupId("g").build())
                .subscribe("t", m -> {}),
            (g, s) -> {
              mock.setPollException(
                  new org.apache.kafka.common.errors.TimeoutException("transient"));
              inBackoff.countDown();
              return mock;
            });
    consumer.start();
    assertThat(inBackoff.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
    Thread.sleep(50);
    long startNanos = System.nanoTime();
    consumer.stop(Duration.ofMillis(500));
    long elapsedMillis =
        java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
    assertThat(elapsedMillis).isLessThan(400L);
  }
}
