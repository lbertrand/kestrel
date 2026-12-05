package io.kestrel.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import io.kestrel.TraceContext;
import io.kestrel.observability.HealthResult;
import io.kestrel.observability.HealthStatus;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.MockConsumer;
import org.apache.kafka.clients.consumer.OffsetResetStrategy;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;

class KafkaMessagingTest {

  @Test
  void publishesToKafkaMockProducerWithTraceContextAndHandlesErrors() {
    MockProducer<String, byte[]> mockProducer =
        new MockProducer<>(true, null, new StringSerializer(), new ByteArraySerializer());
    KafkaMessagePublisher publisher =
        new KafkaMessagePublisher(mockProducer, Duration.ofSeconds(2));

    TraceContext tc = TraceContext.create();
    tc.run(
        () ->
            publisher.publishText(
                "orders", "ord-1", "{\"ok\":true}", Map.of("x-origin", "checkout")));
    // Explicit traceparent header is preserved
    publisher.publishText(
        "orders",
        "ord-2",
        "hi",
        Map.of("traceparent", "00-0123456789abcdef0123456789abcdef-0123456789abcdef-01"));

    assertThat(mockProducer.history()).hasSize(2);
    ProducerRecord<String, byte[]> sent = mockProducer.history().getFirst();
    assertThat(sent.topic()).isEqualTo("orders");
    assertThat(sent.key()).isEqualTo("ord-1");
    assertThat(new String(sent.value(), StandardCharsets.UTF_8)).isEqualTo("{\"ok\":true}");
    assertThat(sent.headers().lastHeader("traceparent")).isNotNull();
    assertThat(sent.headers().lastHeader("x-origin")).isNotNull();

    // Send failure wraps in MessagingException
    mockProducer.sendException = new RuntimeException("broker down");
    assertThatThrownBy(() -> publisher.publish("orders", "k", new byte[] {1}))
        .isInstanceOf(MessagingException.class);
    assertThatThrownBy(() -> publisher.publish(" ", "k", new byte[] {1}))
        .isInstanceOf(IllegalArgumentException.class);

    assertThat(publisher.isHealthy()).isTrue();
    publisher.close();
    publisher.close();
    assertThat(mockProducer.closed()).isTrue();
    assertThat(publisher.isHealthy()).isFalse();
    assertThatThrownBy(() -> publisher.publish("orders", "k", new byte[] {1}))
        .isInstanceOf(MessagingException.class);
  }

  @Test
  void consumesKafkaMockRecordsOnVirtualThreadWithTraceContextCommitsAndHealthCheck()
      throws Exception {
    MockConsumer<String, byte[]> mockConsumer = new MockConsumer<>(OffsetResetStrategy.EARLIEST);
    TopicPartition tp = new TopicPartition("payments", 0);
    mockConsumer.schedulePollTask(
        () -> {
          mockConsumer.rebalance(List.of(tp));
          mockConsumer.updateBeginningOffsets(Map.of(tp, 0L));

          RecordHeaders tpHeaders = new RecordHeaders();
          String traceparent = "00-0123456789abcdef0123456789abcdef-0123456789abcdef-01";
          tpHeaders.add("traceparent", traceparent.getBytes(StandardCharsets.UTF_8));
          mockConsumer.addRecord(
              new ConsumerRecord<>(
                  "payments",
                  0,
                  0L,
                  1000L,
                  org.apache.kafka.common.record.TimestampType.CREATE_TIME,
                  0,
                  0,
                  "pay-1",
                  "first".getBytes(StandardCharsets.UTF_8),
                  tpHeaders,
                  java.util.Optional.empty()));

          RecordHeaders tidHeaders = new RecordHeaders();
          tidHeaders.add("x-trace-id", "custom-tid".getBytes(StandardCharsets.UTF_8));
          mockConsumer.addRecord(
              new ConsumerRecord<>(
                  "payments",
                  0,
                  1L,
                  1001L,
                  org.apache.kafka.common.record.TimestampType.CREATE_TIME,
                  0,
                  0,
                  "pay-2",
                  "boom".getBytes(StandardCharsets.UTF_8),
                  tidHeaders,
                  java.util.Optional.empty()));
        });

    MessagingConfig cfg =
        MessagingConfig.builder("localhost:9092").pollTimeout(Duration.ofMillis(20)).build();
    List<Message> handled = new CopyOnWriteArrayList<>();
    List<String> traces = new CopyOnWriteArrayList<>();
    CountDownLatch twoRecords = new CountDownLatch(2);
    AtomicReference<Throwable> capturedError = new AtomicReference<>();

    KafkaMessageConsumer consumer =
        KafkaMessageConsumer.createWithFactory(
            KafkaMessageConsumer.builder(cfg)
                .errorHandler(
                    (msg, err) -> {
                      capturedError.set(err);
                      twoRecords.countDown();
                    })
                .subscribe(
                    "payments",
                    msg -> {
                      assertThat(Thread.currentThread().isVirtual()).isTrue();
                      traces.add(TraceContext.currentTraceId());
                      if ("boom".equals(msg.payloadAsString())) {
                        throw new IllegalStateException("handler-err");
                      }
                      handled.add(msg);
                      twoRecords.countDown();
                    }),
            groupId -> mockConsumer);

    consumer.start();
    // Idempotent second start
    consumer.start();
    assertThat(twoRecords.await(5, TimeUnit.SECONDS)).isTrue();
    assertThat(handled).hasSize(1);
    assertThat(handled.getFirst().payloadAsString()).isEqualTo("first");
    assertThat(traces).containsExactly("0123456789abcdef0123456789abcdef", "custom-tid");
    assertThat(capturedError.get()).isInstanceOf(IllegalStateException.class);
    assertThat(consumer.processedCount()).isEqualTo(1L);
    assertThat(consumer.isHealthy()).isTrue();

    MessagingHealthCheck hc = MessagingHealthCheck.of(InMemoryMessageBus.create(), consumer);
    HealthResult hr = hc.check();
    assertThat(hr.status()).isEqualTo(HealthStatus.UP);
    assertThat(hr.details()).containsEntry("processedCount", 1L);
    assertThat(MessagingHealthCheck.of(consumer).check().status()).isEqualTo(HealthStatus.UP);

    consumer.stop(Duration.ofSeconds(2));
    assertThat(mockConsumer.closed()).isTrue();

    // Consumer loop failure marks consumer unhealthy -> MessagingHealthCheck DOWN
    MockConsumer<String, byte[]> failingMock = new MockConsumer<>(OffsetResetStrategy.EARLIEST);
    failingMock.schedulePollTask(
        () -> {
          failingMock.setPollException(new org.apache.kafka.common.KafkaException("poll boom"));
        });
    KafkaMessageConsumer failingConsumer =
        KafkaMessageConsumer.createWithFactory(
            KafkaMessageConsumer.builder(cfg).subscribe("payments", m -> {}), g -> failingMock);
    failingConsumer.start();
    long deadline = System.currentTimeMillis() + 3000;
    while (failingConsumer.isHealthy() && System.currentTimeMillis() < deadline) {
      Thread.sleep(10);
    }
    assertThat(failingConsumer.isHealthy()).isFalse();
    assertThat(MessagingHealthCheck.of(failingConsumer).check().status())
        .isEqualTo(HealthStatus.DOWN);
    failingConsumer.stop(Duration.ofSeconds(1));

    assertThatThrownBy(() -> KafkaMessageConsumer.builder(cfg).build())
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> KafkaMessageConsumer.builder(cfg).subscribe(" ", m -> {}))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> KafkaMessageConsumer.builder(cfg).subscribe("t", " ", 1, m -> {}))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> KafkaMessageConsumer.builder(cfg).subscribe("t", "g", 0, m -> {}))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
