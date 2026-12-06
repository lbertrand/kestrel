package io.kestrel.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import io.kestrel.Config;
import io.kestrel.TraceContext;
import io.kestrel.media.MediaWriter;
import io.kestrel.observability.HealthResult;
import io.kestrel.observability.HealthStatus;
import io.kestrel.outbox.OutboxDispatcher;
import io.kestrel.outbox.OutboxEvent;

import org.junit.jupiter.api.Test;

class MessagingCoreTest {

  private static final MediaWriter<String> JSON_STRING_WRITER =
      new MediaWriter<>() {
        @Override
        public String contentType() {
          return "application/json";
        }

        @Override
        public void write(String value, OutputStream out) {
          try {
            out.write(("\"" + value + "\"").getBytes(StandardCharsets.UTF_8));
          } catch (Exception ex) {
            throw new RuntimeException(ex);
          }
        }
      };

  @Test
  void validatesMessageImmutabilityAndHelpers() {
    byte[] raw = "hello".getBytes(StandardCharsets.UTF_8);
    Instant now = Instant.now();
    Message msg = new Message(" orders ", "k1", raw, Map.of("X-Env", "prod"), now);
    raw[0] = 'X';
    assertThat(msg.topic()).isEqualTo("orders");
    assertThat(msg.key()).isEqualTo("k1");
    assertThat(msg.payloadAsString()).isEqualTo("hello");
    byte[] readCopy = msg.payload();
    readCopy[0] = 'Y';
    assertThat(msg.payloadAsString()).isEqualTo("hello");
    assertThat(msg.header("X-Env")).contains("prod");
    assertThat(msg.header("x-env")).contains("prod");
    assertThat(msg.header("missing")).isEmpty();
    assertThat(msg.timestamp()).isEqualTo(now);
    assertThat(msg.toString()).contains("orders").contains("payloadBytes=5");

    Message same =
        new Message(
            "orders", "k1", "hello".getBytes(StandardCharsets.UTF_8), Map.of("X-Env", "prod"), now);
    assertThat(msg).isNotEqualTo("other");
    assertThat(msg).isEqualTo(same).hasSameHashCodeAs(same);
    assertThat(msg.hashCode())
        .isNotZero()
        .isNotEqualTo(Message.text("orders", "k1", "other").hashCode());
    assertThat(msg).isNotEqualTo(Message.text("orders", "k1", "other"));
    assertThat(msg)
        .isNotEqualTo(
            new Message(
                "other",
                "k1",
                "hello".getBytes(StandardCharsets.UTF_8),
                Map.of("X-Env", "prod"),
                now));
    assertThat(msg)
        .isNotEqualTo(
            new Message(
                "orders",
                "k2",
                "hello".getBytes(StandardCharsets.UTF_8),
                Map.of("X-Env", "prod"),
                now));
    assertThat(msg)
        .isNotEqualTo(
            new Message("orders", "k1", "hello".getBytes(StandardCharsets.UTF_8), Map.of(), now));

    assertThatThrownBy(() -> Message.text(" ", "k", "v"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void buildsMessagingConfigFromBuilderAndConfig() {
    MessagingConfig built =
        MessagingConfig.builder("localhost:9092")
            .defaultGroupId("billing")
            .clientId("billing-svc")
            .pollTimeout(Duration.ofMillis(150))
            .sendTimeout(Duration.ofSeconds(5))
            .property("compression.type", "lz4")
            .build();
    assertThat(built.bootstrapServers()).isEqualTo("localhost:9092");
    assertThat(built.defaultGroupId()).isEqualTo("billing");
    assertThat(built.clientId()).isEqualTo("billing-svc");
    assertThat(built.pollTimeout()).isEqualTo(Duration.ofMillis(150));
    assertThat(built.sendTimeout()).isEqualTo(Duration.ofSeconds(5));
    assertThat(built.properties()).containsEntry("compression.type", "lz4");
    assertThat(built.toProducerProperties())
        .containsEntry("acks", "all")
        .containsEntry("compression.type", "lz4");
    assertThat(built.toConsumerProperties("custom-grp"))
        .containsEntry("group.id", "custom-grp")
        .containsEntry("enable.auto.commit", "false")
        .containsEntry("compression.type", "lz4");
    assertThat(built.toConsumerProperties("custom-grp", "0"))
        .containsEntry("client.id", "billing-svc-0");

    Config cfg =
        Config.fromMap(
            Map.of(
                "kestrel.messaging.bootstrap-servers", "kafka:9092",
                "kestrel.messaging.group-id", "orders-grp",
                "kestrel.messaging.client-id", "orders-cli",
                "kestrel.messaging.poll-timeout", "PT0.3S",
                "kestrel.messaging.send-timeout", "PT8S"));
    MessagingConfig loaded = MessagingConfig.fromConfig(cfg);
    assertThat(loaded.bootstrapServers()).isEqualTo("kafka:9092");
    assertThat(loaded.defaultGroupId()).isEqualTo("orders-grp");
    assertThat(loaded.clientId()).isEqualTo("orders-cli");
    assertThat(loaded.pollTimeout()).isEqualTo(Duration.ofMillis(300));
    assertThat(loaded.sendTimeout()).isEqualTo(Duration.ofSeconds(8));

    assertThatThrownBy(() -> MessagingConfig.builder(" "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> MessagingConfig.builder("k:9092").defaultGroupId(" "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> MessagingConfig.builder("k:9092").clientId(" "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> MessagingConfig.builder("k:9092").pollTimeout(Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> MessagingConfig.builder("k:9092").sendTimeout(Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> MessagingConfig.builder("k:9092").property(" ", "v"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void dispatchesSyncAndAsyncMessagesWithTraceContextAndOutboxBridge() throws Exception {
    InMemoryMessageBus bus = InMemoryMessageBus.create();
    bus.start();
    assertThat(bus.isHealthy()).isTrue();

    List<Message> received = new CopyOnWriteArrayList<>();
    AtomicReference<String> handlerTraceId = new AtomicReference<>();
    bus.subscribe(
        "order.created",
        "orders-group",
        2,
        msg -> {
          handlerTraceId.set(TraceContext.currentTraceId());
          received.add(msg);
        });

    TraceContext callerTrace = TraceContext.create();
    callerTrace.run(
        () -> bus.publishJson("order.created", "ord-1", "payload-1", JSON_STRING_WRITER));
    assertThat(received).hasSize(1);
    assertThat(received.getFirst().payloadAsString()).isEqualTo("\"payload-1\"");
    assertThat(received.getFirst().header("content-type")).contains("application/json");
    assertThat(received.getFirst().header("traceparent")).isPresent();
    assertThat(handlerTraceId.get()).isEqualTo(callerTrace.traceId());
    assertThat(bus.published("order.created")).hasSize(1);
    assertThat(bus.published()).hasSize(1);

    // Outbox bridge default and custom topic
    OutboxEvent event =
        new OutboxEvent(
            42L,
            "order.created",
            "Order",
            "ord-42",
            "{\"id\":42}",
            OutboxEvent.Status.PENDING,
            0,
            Instant.now(),
            null,
            Instant.now());
    OutboxDispatcher defaultBridge = OutboxMessageBridge.toDispatcher(bus);
    defaultBridge.dispatch(event);
    assertThat(received).hasSize(2);
    assertThat(received.get(1).key()).isEqualTo("ord-42");
    assertThat(received.get(1).header("event-id")).contains("42");

    OutboxDispatcher customBridge =
        OutboxMessageBridge.toDispatcher(bus, ev -> "dlq." + ev.aggregateType());
    customBridge.dispatch(event);
    assertThat(bus.published("dlq.Order")).hasSize(1);

    // Health check UP then DOWN after stop
    MessagingHealthCheck health = MessagingHealthCheck.of(bus);
    HealthResult up = health.check();
    assertThat(up.status()).isEqualTo(HealthStatus.UP);
    assertThat(up.details()).containsEntry("publisherHealthy", true);

    bus.stop(Duration.ofSeconds(1));
    assertThat(bus.isHealthy()).isFalse();
    assertThat(health.check().status()).isEqualTo(HealthStatus.DOWN);
    assertThatThrownBy(() -> bus.publishText("order.created", "k", "v", Map.of()))
        .isInstanceOf(MessagingException.class);

    bus.clear();
    assertThat(bus.published()).isEmpty();

    // Async bus dispatches on virtual thread and wraps handler errors
    InMemoryMessageBus asyncBus = InMemoryMessageBus.async();
    CountDownLatch asyncLatch = new CountDownLatch(1);
    asyncBus.subscribe(
        "async.topic",
        msg -> {
          assertThat(Thread.currentThread().isVirtual()).isTrue();
          asyncLatch.countDown();
        });
    asyncBus.publish("async.topic", null, "hi".getBytes(StandardCharsets.UTF_8));
    assertThat(asyncLatch.await(5, TimeUnit.SECONDS)).isTrue();
    asyncBus.close();

    InMemoryMessageBus failingBus = InMemoryMessageBus.create();
    failingBus.subscribe(
        "fail.topic",
        msg -> {
          throw new IllegalStateException("boom");
        });
    assertThatThrownBy(() -> failingBus.publish("fail.topic", "k", new byte[] {1}))
        .isInstanceOf(MessagingException.class);
    assertThatThrownBy(() -> failingBus.subscribe("x", " ", 1, m -> {}))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> failingBus.subscribe("x", "g", 0, m -> {}))
        .isInstanceOf(IllegalArgumentException.class);

    failingBus.publish(
        "no-subs",
        null,
        new byte[] {1},
        Map.of("traceparent", "00-0123456789abcdef0123456789abcdef-0123456789abcdef-01"));
    MessagePublisher minimalPub = (topic, key, payload, headers) -> {};
    assertThat(minimalPub.isHealthy()).isTrue();
    minimalPub.close();

    InMemoryMessageBus bounded = InMemoryMessageBus.create(2);
    bounded.publishText("t", "1", "a", Map.of());
    bounded.publishText("t", "2", "b", Map.of());
    bounded.publishText("t", "3", "c", Map.of());
    assertThat(bounded.published()).hasSize(2);
    assertThat(bounded.published().getFirst().key()).isEqualTo("2");
    bounded.close();

    // Async bus with maxHistory=0, concurrency=1, failing handler + graceful drain
    InMemoryMessageBus asyncNoHistory = InMemoryMessageBus.async(0);
    CountDownLatch handled = new CountDownLatch(1);
    asyncNoHistory.subscribe(
        "async.cap",
        "grp",
        1,
        msg -> {
          handled.countDown();
          throw new IllegalStateException("async boom");
        });
    asyncNoHistory.publishText("async.cap", "k", "v", Map.of());
    assertThat(handled.await(5, TimeUnit.SECONDS)).isTrue();
    assertThat(asyncNoHistory.published()).isEmpty();
    asyncNoHistory.stop(Duration.ofSeconds(1));

    // Case-insensitive Traceparent and X-Trace-Id header extraction in InMemoryMessageBus
    InMemoryMessageBus traceBus = InMemoryMessageBus.create(0);
    AtomicReference<String> extractedTrace = new AtomicReference<>();
    traceBus.subscribe("trace.test", msg -> extractedTrace.set(TraceContext.currentTraceId()));
    traceBus.publishText("trace.test", "1", "a", Map.of("X-Trace-Id", "custom-trace-77"));
    assertThat(extractedTrace.get()).isEqualTo("custom-trace-77");
    traceBus.publishText(
        "trace.test",
        "2",
        "b",
        Map.of("Traceparent", "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01"));
    assertThat(extractedTrace.get()).isEqualTo("0af7651916cd43dd8448eb211c80319c");
    traceBus.close();
  }
}
