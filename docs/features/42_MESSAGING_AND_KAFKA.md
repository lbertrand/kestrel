# Phase 42: Zero-Reflection Messaging & Kafka Bridge (Triple-Module)

## 1. Vision

Phase 38 introduced the `OutboxDispatcher` SPI for reliable event persistence and relay, but services also need a broker-agnostic, zero-reflection messaging abstraction to publish outbox events to Apache Kafka (or an in-memory bus in tests) and consume topic messages on virtual threads with W3C `TraceContext` propagation and typed `@Json` deserialization.

Phase 42 provides a **symmetrical Triple-Module (`kestrel-features-messaging`, `kestrel-aot-features-messaging-api`, `kestrel-aot-features-messaging`)** with a clean `MessagePublisher` / `MessageListener` runtime, optional `kafka-clients` adapter, direct `OutboxDispatcher` bridge, and compile-time `@MessageListener` AOT wiring.

---

## 2. Technical Rationale

* **Broker-Agnostic Core + Optional Kafka**: `kestrel-features-messaging` defines `Message`, `MessagePublisher`, `MessageHandler`, and `InMemoryMessageBus` with zero broker dependencies; `org.apache.kafka:kafka-clients` is `<optional>true</optional>` so apps using only in-memory or custom brokers pay zero dependency cost.
* **Virtual-Thread Consumer Loops & Graceful Drain**: `KafkaMessageConsumer` implements `LifecycleComponent`, polls on dedicated virtual threads with explicit commit semantics, binds `ScopedValue<TraceContext>` from W3C `traceparent` headers on every record, and drains cleanly on `stop(Duration)`.
* **Direct Outbox Integration & Zero-Reflection Codegen**: `OutboxMessageBridge.toDispatcher(MessagePublisher)` plugs straight into Phase 38's `OutboxRelay`. `@MessageListener` methods on `@Singleton` beans are validated at compile time and compiled into direct `JsonCodec<T>` decoders and `LifecycleComponent` registrations in `*_AotApplication`.

---

## 3. Specification

### 3.1 Runtime (`kestrel-features-messaging` — `io.kestrel.messaging`)
* **`Message` (immutable record)**: `String topic`, `@Nullable String key`, `byte[] payload`, `Map<String, String> headers`, `Instant timestamp`.
* **`MessagePublisher` (interface, `AutoCloseable`)**: `void publish(String topic, @Nullable String key, byte[] payload, Map<String, String> headers)`, `<T> void publishJson(String topic, @Nullable String key, T payload, MediaWriter<T> writer)`.
* **`MessageHandler` (`@FunctionalInterface`)**: `void onMessage(Message message) throws Exception`.
* **Implementations**:
  * `InMemoryMessageBus` (`implements MessagePublisher, LifecycleComponent`, synchronous/virtual-thread dispatch for tests).
  * `KafkaMessagePublisher` & `KafkaMessageConsumer` (optional `kafka-clients`, `MessagingConfig`, `OutboxMessageBridge.toDispatcher(MessagePublisher)`).
  * `MessagingHealthCheck` (`kestrel-features-observability` `<optional>true</optional>`).

### 3.2 AOT API & Processor (`kestrel-aot-features-messaging-api` & `kestrel-aot-features-messaging`)
* **`@MessageListener` (`io.kestrel.aot.messaging.MessageListener`)**:
  * `@Target(ElementType.METHOD)`, `@Retention(RetentionPolicy.CLASS)`.
  * Attributes: `String topic()`, `String groupId() default ""`, `int concurrency() default 1`.
* **Compile-Time Validation (`MessagingAotExtension`)**:
  * Rejects blank `topic`, `concurrency <= 0`, non-`@Singleton` owners, `private`/`static` methods, or parameters other than `Message`, `String`, `byte[]`, or `@Json`-annotated record/class.
  * Hoists `JsonCodec<T>` and wires `KafkaMessageConsumer` / `InMemoryMessageBus` subscriptions directly into `*_AotApplication`.

---

## 4. Implementation Plan

1. Create `kestrel-features-messaging` (`Message`, `MessagePublisher`, `MessageHandler`, `InMemoryMessageBus`, optional `KafkaMessagePublisher`/`KafkaMessageConsumer`, `OutboxMessageBridge`, optional `MessagingHealthCheck`) with unit and integration tests (`>= 85%` Pitest).
2. Create `kestrel-aot-features-messaging-api` (`@MessageListener`) and `kestrel-aot-features-messaging` (`MessagingAotExtension`) with `compile-testing` verification.
3. Wire all 3 modules into `pom.xml`, `kestrel-bom`, `kestrel-aot-processors`, and `kestrel-architecture-tests`.
4. Verify with Spotless, full reactor `./mvnw clean verify`, and Pitest.
