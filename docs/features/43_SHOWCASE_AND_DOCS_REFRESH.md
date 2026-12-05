# Phase 43: Showcase Examples & Documentation Refresh

## 1. Vision

Across Phases 1–42, Kestrel has grown into a full-stack, zero-reflection Java 25 web framework spanning HTTP primitives, JDBC migrations and repositories, security, bounded caching, rate limiting, idempotency, transactional outbox, distributed locking, WebSockets, and messaging. Existing examples and top-level docs only highlight earlier tiers, leaving new adopters without an end-to-end reference of how these pieces compose.

Phase 43 refreshes `kestrel-example` (Programmatic) and `kestrel-aot-example` (AOT) into cohesive, runnable reference services and updates `README.md` and `docs/design.md` to reflect the complete architecture.

---

## 2. Technical Rationale

* **Living Reference Implementations**: Maintaining parity between `kestrel-example` (Programmatic) and `kestrel-aot-example` (AOT) proves both modes support identical production capabilities with zero runtime reflection and serves as an end-to-end integration test of cross-feature composition.
* **Accurate Onboarding & Architecture Docs**: Refreshing `README.md` and `docs/design.md` ensures quickstarts point directly to `kestrel-bom`, `kestrel-starter-web` / `kestrel-starter-aot-web`, `kestrel-aot-processors`, and Java 25 Project Leyden AOT Cache commands rather than outdated manual module lists.

---

## 3. Specification

### 3.1 Showcase Refresh (`kestrel-example` & `kestrel-aot-example`)
* **`kestrel-aot-example`**: Production-style reference microservice exercising `@Kestrel`, `@Migrations`, `@Repository`, `@Mapper`, `@Valid`, `@CacheSpec`, `@RateLimit`, `@Idempotent`, `@OutboxRelay` / `@OutboxHandler`, `@Compress` / `@CacheControl`, `@DistributedLock`, `@WebSocket`, `@MessageListener`, `@Observe(jsonLogging = true, accessLog = true)`, `@OpenApi`, Project Leyden AOT Cache training/run scripts, and `@KestrelAotTest` slice + `@MockBean` tests.
* **`kestrel-example`**: Programmatic parity example explicitly composing `Database`, `Cache`, `RateLimiter`, `IdempotencyFilter`, `Outbox` / `OutboxRelay`, `LockManager`, `CompressionFilter`, `OpenApi`, and `Observability` with zero AOT processors.

### 3.2 Documentation Overhaul (`README.md` & `docs/design.md`)
* **`README.md`**: Updated feature matrix, `kestrel-bom` + `kestrel-starter-*` + `kestrel-aot-processors` quickstarts (Maven & Gradle), and Java 25 Leyden AOT Cache + Compact Object Headers benchmarks/commands.
* **`docs/design.md`**: Updated Triple-Module catalog, core runtime architecture diagram, and AOT extension pipeline overview.

---

## 4. Implementation Plan

1. Upgrade `kestrel-example` and `kestrel-aot-example` with full-stack integration tests covering all composed features.
2. Refresh `README.md` and `docs/design.md` to match the current module layout and recommended coordinates.
3. Verify with Spotless, Checkstyle, Error Prone/NullAway, and full reactor `./mvnw -o clean verify`.
