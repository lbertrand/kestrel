package io.kestrel.messaging;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import io.kestrel.TraceContext;

import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.jspecify.annotations.Nullable;

/**
 * Zero-reflection Apache Kafka {@link MessagePublisher} propagating W3C {@link TraceContext}
 * headers and closing cleanly.
 */
public final class KafkaMessagePublisher implements MessagePublisher {

  private final Producer<String, byte[]> producer;
  private final Duration sendTimeout;
  private final AtomicBoolean closed = new AtomicBoolean(false);

  KafkaMessagePublisher(Producer<String, byte[]> producer, Duration sendTimeout) {
    this.producer = Objects.requireNonNull(producer, "producer must not be null");
    this.sendTimeout = Objects.requireNonNull(sendTimeout, "sendTimeout must not be null");
  }

  /** Creates a {@link KafkaMessagePublisher} backed by a {@link KafkaProducer}. */
  public static KafkaMessagePublisher create(MessagingConfig config) {
    Objects.requireNonNull(config, "config must not be null");
    Producer<String, byte[]> producer =
        new KafkaProducer<>(
            config.toProducerProperties(), new StringSerializer(), new ByteArraySerializer());
    return new KafkaMessagePublisher(producer, config.sendTimeout());
  }

  @Override
  public void publish(
      String topic, @Nullable String key, byte[] payload, Map<String, String> headers) {
    if (closed.get()) {
      throw new MessagingException("KafkaMessagePublisher is closed");
    }
    if (topic == null || topic.isBlank()) {
      throw new IllegalArgumentException("topic must not be null or blank");
    }
    Objects.requireNonNull(payload, "payload must not be null");
    Objects.requireNonNull(headers, "headers must not be null");

    List<Header> kafkaHeaders = buildHeaders(headers);
    ProducerRecord<String, byte[]> record =
        new ProducerRecord<>(topic.trim(), null, key, payload.clone(), kafkaHeaders);
    try {
      producer.send(record).get(sendTimeout.toMillis(), TimeUnit.MILLISECONDS);
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw new MessagingException("Interrupted while publishing to Kafka topic " + topic, ex);
    } catch (ExecutionException | TimeoutException | RuntimeException ex) {
      throw new MessagingException("Failed to publish to Kafka topic " + topic, ex);
    }
  }

  @Override
  public boolean isHealthy() {
    return !closed.get();
  }

  @Override
  public void close() {
    if (closed.compareAndSet(false, true)) {
      producer.close(sendTimeout);
    }
  }

  private static List<Header> buildHeaders(Map<String, String> headers) {
    List<Header> list = new ArrayList<>(headers.size() + 1);
    boolean hasTraceparent = false;
    for (Map.Entry<String, String> entry : headers.entrySet()) {
      if ("traceparent".equalsIgnoreCase(entry.getKey())) {
        hasTraceparent = true;
      }
      list.add(new RecordHeader(entry.getKey(), entry.getValue().getBytes(StandardCharsets.UTF_8)));
    }
    if (!hasTraceparent && TraceContext.CURRENT.isBound()) {
      list.add(
          new RecordHeader(
              "traceparent",
              TraceContext.CURRENT.get().toTraceparent().getBytes(StandardCharsets.UTF_8)));
    }
    return list;
  }
}
