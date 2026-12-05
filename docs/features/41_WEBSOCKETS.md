# Phase 41: Virtual-Thread WebSockets (Triple-Module)

## 1. Vision

Real-time dashboards, collaborative editors, and bidirectional streaming APIs require full-duplex WebSocket connections without giving up Kestrel's facade integrity, virtual-thread concurrency, or zero-reflection JSON codecs. Exposing Helidon's underlying `WsListener` directly would leak framework internals and bypass `MediaCodec<T>`, `TraceContext`, and `SecurityContext`.

Phase 41 provides a **symmetrical Triple-Module (`kestrel-features-websocket`, `kestrel-aot-features-websocket-api`, `kestrel-aot-features-websocket`)** wrapping Helidon `4.5.7` Níma WebSockets behind a library-agnostic, virtual-thread-native facade with compile-time `@WebSocket` endpoint codegen.

---

## 2. Technical Rationale

* **Facade Integrity**: Public APIs expose only `io.kestrel.websocket.*` (`WebSocketSession`, `WebSocketEndpoint`, `WebSocketRooms`, `WebSocketCloseReason`); Helidon `io.helidon.webserver.websocket.*` types remain strictly package/implementation-internal, enforced by `FacadeIntegrityArchTest`.
* **Zero-Reflection Typed Messages**: `WebSocketSession.send(T payload, MediaWriter<T> writer)` and `@OnMessage` `@Json`-annotated record parameters use direct `JsonCodec<T>` instances hoisted at compile time — zero runtime reflection.
* **`ScopedValue` & Room Broadcasts**: Each WebSocket lifecycle callback (`onOpen`, `onMessage`, `onClose`, `onError`) runs on a virtual thread with `TraceContext` (and optional `SecurityContext` principal from the upgrade handshake) bound via Java 25 `ScopedValue`. `WebSocketRooms` provides lock-free concurrent room membership and non-blocking broadcast.

---

## 3. Specification

### 3.1 Runtime (`kestrel-features-websocket` — `io.kestrel.websocket`)
* **`WebSocketSession` (interface)**:
  * `String id()`, `String path()`, `Optional<String> pathParam(String name)`, `Optional<String> header(String name)`, `Optional<String> queryParam(String name)`, `String traceId()`, `boolean isOpen()`.
  * `void sendText(String text)`, `void sendBinary(byte[] bytes)`, `<T> void send(T payload, MediaWriter<T> writer)`.
  * `void close()`, `void close(int code, String reason)`.
* **`WebSocketEndpoint` (interface)**: `onOpen(WebSocketSession)`, `onText(WebSocketSession, String)`, `onBinary(WebSocketSession, byte[])`, `onClose(WebSocketSession, WebSocketCloseReason)`, `onError(WebSocketSession, Throwable)`.
* **`WebSocketRooms` (`final`, thread-safe)**: `join(String room, WebSocketSession)`, `leave(String room, WebSocketSession)`, `leaveAll(WebSocketSession)`, `broadcastText(String room, String text)`, `<T> void broadcast(String room, T payload, MediaWriter<T> writer)`, `roomSize(String room)`.
* **`WebSockets` feature (`KestrelBuilder` integration)**: `WebSockets.builder().endpoint("/ws/chat/{room}", endpoint).maxFrameBytes(65536).idleTimeout(Duration.ofMinutes(5)).build()`.

### 3.2 AOT API & Processor (`kestrel-aot-features-websocket-api` & `kestrel-aot-features-websocket`)
* **`@WebSocket` (`io.kestrel.aot.websocket.WebSocket`)**: `@Target(ElementType.TYPE)`, `String value()`, `int maxFrameBytes() default 65536`, `String idleTimeout() default "PT5M"`.
* **Lifecycle annotations**: `@OnOpen`, `@OnMessage`, `@OnClose`, `@OnError` (`@Target(ElementType.METHOD)`).
* **Compile-Time Validation (`WebSocketAotExtension`)**:
  * Rejects duplicate `@WebSocket` paths, non-`@Singleton` endpoints, invalid path parameters, multiple `@OnOpen`/`@OnClose`/`@OnError`, or `@OnMessage` parameters that are not `String`, `byte[]`, or `@Json`-annotated record/class.
  * Generates `<Endpoint>_WebSocketEndpoint` and wires `WebSockets.builder()...` directly into `*_AotApplication`.

---

## 4. Implementation Plan

1. Create `kestrel-features-websocket` wrapping Helidon Níma WebSockets with `WebSocketSession`, `WebSocketEndpoint`, `WebSocketRooms`, and live Helidon WebSocket client integration tests (`>= 85%` Pitest).
2. Create `kestrel-aot-features-websocket-api` (`@WebSocket`, `@OnOpen`, `@OnMessage`, `@OnClose`, `@OnError`) and `kestrel-aot-features-websocket` (`WebSocketAotExtension`) with `compile-testing` verification.
3. Wire all 3 modules into `pom.xml`, `kestrel-bom`, `kestrel-aot-processors`, and `kestrel-architecture-tests` (including `FacadeIntegrityArchTest`).
4. Verify with Spotless, full reactor `./mvnw clean verify`, and Pitest.
