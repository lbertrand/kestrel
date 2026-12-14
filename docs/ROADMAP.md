# Kestrel Post-1.0.0 Roadmap

**Status**: Kestrel `1.0.0` is feature-complete and validated end-to-end against the standalone 3-service dogfood system ([`examples/order-platform/`](../examples/order-platform/README.md)) on Java 25, PostgreSQL 17, and Redpanda with **0 virtual-thread pinning events**.

Each roadmap item below will receive a dedicated `docs/features/XX_NAME.md` specification (**Vision**, **Technical Rationale**, **Specification**, **Implementation Plan**) when scheduled for implementation.

---

## `1.1.0` — Developer Tooling, Packaging & Contract Testing

1. **`kestrel-maven-plugin` (Packaging, Leyden & Dev Loop)**
   - `kestrel:package`: Automated shaded/thin JAR packaging with `ServicesResourceTransformer` (`META-INF/services/*` merging) and `ManifestResourceTransformer` out of the box.
   - `kestrel:leyden`: Automated Java 25 Project Leyden AOT cache training (`-XX:AOTCacheOutput`) and verification.
   - `kestrel:dev`: Fast incremental compile + restart loop for local development.

2. **`kestrel-starter-test` (Unified Test Coordinate)**
   - Single test starter / BOM alignment pinning `kestrel-aot-testing`, JUnit Jupiter, and AssertJ so external services do not have to manage test dependency versions manually.

3. **OpenAPI-Driven Contract Testing & `KestrelStubServer`**
   - **Compile-time `@HttpClient` vs. OpenAPI 3.1 verifier**: Validates consumer `@HttpClient` interfaces (HTTP verbs, path templates, parameters, `@Body` DTOs, and return DTOs) against a producer's published `openapi.json` at build/test time without starting a server.
   - **Producer schema conformance in `kestrel-testing`**: Opt-in `KestrelClient` assertion mode verifying live integration test responses (status codes, `Content-Type`, JSON fields) against generated `META-INF/kestrel/openapi.json`.
   - **Zero-reflection `KestrelStubServer`**: Lightweight Loom-native test server in `kestrel-testing` (built on `Kestrel.create().port(0)`) for testing outbound `@HttpClient` retries, circuit breakers, timeouts, and RFC 9457 error handling without Jetty/WireMock.

4. **Dogfooding DX Polish**
   - `StaticFiles.welcome("index.html")` default welcome file so `GET /` serves `index.html`.
   - `@HealthCheck` support on `@Factory` `@Bean` methods in addition to `HealthCheck` classes.
   - `KestrelClientResponse` ergonomic shortcuts (`.body(codec)` / `.bodyString()`).
   - Container deployment ergonomics (`SERVER_HOST=0.0.0.0` profile / documentation).

---

## `1.2.0` — Cloud-Native Protocols & Horizontal Scale

5. **Redis / Valkey Backend (`kestrel-features-redis`)**
   - Zero-reflection Redis/Valkey implementations of Kestrel's existing SPIs: `Cache<K, V>`, `LockManager`, `IdempotencyStore`, and distributed `RateLimiter` for multi-replica horizontal scaling.

6. **PostgreSQL `LISTEN/NOTIFY` Outbox Wakeup**
   - Event-driven wakeup for `OutboxRelay` eliminating the 500 ms polling floor (dropping end-to-end `Order -> Outbox -> Kafka -> Notification` latency from ~180 ms to <15 ms) while retaining polling as a safety fallback.

7. **Virtual-Thread gRPC Triple-Module (`kestrel-features-grpc` + AOT)**
   - Wraps Helidon 4's native Loom HTTP/2 + gRPC runtime with zero-reflection Protobuf service wiring and automatic `TraceContext` / `SecurityContext` `ScopedValue` propagation.

8. **First-Class TLS / mTLS, HTTP/2 & OTLP Export**
   - Zero-reflection config keys (`server.tls.*`, `server.http2.*`) and native OpenTelemetry OTLP trace/metric export alongside `/observe/metrics`.

---

## `1.3.0+` — Event-Driven & Data Depth

9. **Compile-Time AsyncAPI 3.0 Generation**
   - Build-time `asyncapi.json` / `asyncapi.yaml` generation from `@MessageListener`, `@OutboxHandler`, and `@WebSocket` annotations (mirroring `kestrel-aot-features-openapi`).

10. **Additional Messaging Adapters & Repository Batching**
    - Broker adapters for NATS JetStream, AWS SQS/SNS, and RabbitMQ behind `MessagePublisher` / `MessageHandler`.
    - JDBC `@BatchInsert` / batch update operations and cursor-pagination helpers in `@Repository`.

---

## Explicit Non-Goals (Protecting Kestrel's Identity)

To preserve ~120 ms cold startup, ~25k+ req/s single-node throughput, and **0 virtual-thread pinning**:
- No JPA/Hibernate ORM or runtime entity proxies.
- No runtime classpath scanning or reflection-based DI.
- No dynamic proxies or runtime bytecode weaving.
- No heavy external contract-testing DSL/broker wrappers (e.g., Pact/Spring Cloud Contract) in core.
