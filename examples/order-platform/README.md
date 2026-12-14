# Order Platform — Kestrel Standalone Dogfood System

A standalone 3-service Maven project (outside `kestrel-parent`, consuming `io.kestrel:kestrel-bom:1.0.0-SNAPSHOT`) demonstrating Kestrel in both **AOT** and **Programmatic** modes with PostgreSQL 17 and Redpanda (Kafka).

## Architecture

- **`inventory-service` (`:8081`, AOT)**: `kestrel-starter-aot-web`, `@Migrations`, `@Repository`, `@Mapper`, `@CacheSpec`, `@RateLimit`, `@Compress`, `@CacheControl`, `@OpenApi`, `@Observe`.
- **`order-service` (`:8082`, AOT)**: `kestrel-starter-aot-web`, `@RolesAllowed` JWT auth, `@Idempotent`, declarative `@HttpClient` (`@Retry`, `@CircuitBreaker`, `@Timeout`, `@Bulkhead`) calling `inventory-service`, transactional `@OutboxRelay` → Kafka `orders.events`, `@Scheduled` + `@DistributedLock`.
- **`notification-service` (`:8083`, Programmatic)**: `kestrel-starter-web` (zero annotation processors), `KafkaMessageConsumer` → `WebSocketRooms` (`/ws/orders`) & `SseEmitter` (`/notifications/stream`), `StaticFiles` live UI (`/index.html`), `DynamicConfig` + `ConfigRef<String>`, `Cors`.

## Quick Start

1. Build & test all 3 services (install `kestrel` `1.0.0-SNAPSHOT` from repo root first if not already in `~/.m2`):

   ```bash
   ./mvnw -f examples/order-platform/pom.xml test package
   ```

2. Start PostgreSQL, Redpanda, and all 3 services:

   ```bash
   cd examples/order-platform
   docker compose up --build
   ```

3. Generate a dev `CUSTOMER` JWT and place an idempotent order:

   ```bash
   # OpenAPI docs
   open http://localhost:8081/scalar
   open http://localhost:8082/scalar

   # Live notification dashboard (SSE/WebSocket)
   open http://localhost:8083/index.html

   # Check initial inventory
   curl -s http://localhost:8081/inventory/WIDGET-1
   ```

4. Java 25 Project Leyden AOT Cache (optional):

   ```bash
   java -XX:AOTCacheOutput=inventory.aot -XX:+UseCompactObjectHeaders -jar inventory-service/target/inventory-service-1.0.0-SNAPSHOT-all.jar
   java -XX:AOTCache=inventory.aot -XX:+UseCompactObjectHeaders -jar inventory-service/target/inventory-service-1.0.0-SNAPSHOT-all.jar
   ```

## Performance & Concurrency Benchmark

Run the self-contained benchmark, Leyden AOT startup/RSS comparison, oversell/rate-limit stress, WebSocket/SSE fan-out, and JFR virtual-thread pinning check against local shaded JARs:

```bash
./perf/run-perf.sh
```

Or run the load/concurrency scenarios against an already-running `docker compose up` stack:

```bash
./perf/run-perf.sh --compose
```
