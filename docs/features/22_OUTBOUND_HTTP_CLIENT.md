# Feature: Production Outbound HTTP Client

## Vision
Provide a production-grade, virtual-thread-native outbound HTTP client (`KestrelHttpClient`) that pairs zero-reflection `MediaCodec<T>` serialization and automatic W3C `TraceContext` propagation with optional compile-time declarative `@HttpClient` interfaces—giving downstream service calls the same "Write Blocking, Run Async" ergonomics as Kestrel server routes.

## Technical Rationale
Kestrel currently includes `KestrelClient` only inside `kestrel-testing`. In production services, calling downstream REST APIs requires `java.net.http.HttpClient` boilerplate for timeouts, JSON serialization, error decoding, resource shutdown, and `traceparent` propagation. Wrapping `java.net.http.HttpClient` behind a library-agnostic `KestrelHttpClient` facade preserves Facade Integrity, eliminates runtime reflection via `MediaReader<T>` / `MediaWriter<T>`, participates in `LifecycleComponent` / `AutoCloseable` shutdown, and lets AOT compile declarative `@HttpClient` interfaces into plain `KestrelHttpClient` calls with zero proxies.

## Specification

### 1. Triple-Module Layout
*   **Runtime (`kestrel-features-http-client`)**: Programmatic client, builder, response, and exception types under `io.kestrel.httpclient`. Never exposes `java.net.http.*` types on public signatures.
*   **Metadata (`kestrel-aot-features-http-client-api`)**: `@HttpClient(baseUrl = "", configPrefix = "")` under `io.kestrel.aot.httpclient` (reusing `@Get`, `@Post`, `@Put`, `@Delete`, `@Patch`, `@PathParam`, `@QueryParam`, `@HeaderParam`, `@Body`, `@Json`, `@Text`).
*   **AOT (`kestrel-aot-features-http-client`)**: `HttpClientAotExtension` generating `<Interface>_HttpClientImpl` and wiring it into `*_AotApplication` via `BeanGraphPlanner`.

### 2. Programmatic API (`kestrel-features-http-client`)
*   `KestrelHttpClient` implementing `LifecycleComponent` and `AutoCloseable`:
    *   `KestrelHttpClient.builder()` (`baseUrl`, `connectTimeout`, `requestTimeout`, `defaultHeader`, `propagateTraceContext(true)` default).
    *   `KestrelHttpClient.fromConfig(Config config, String prefix)` reading `base-url`, `connect-timeout`, `request-timeout`.
    *   Request methods: `get(String path)`, `post(String path)`, `put(String path)`, `delete(String path)`, `patch(String path)`.
    *   Automatic `traceparent` header injection from `TraceContext.current()` when `propagateTraceContext` is enabled.
*   `HttpClientRequest`: `pathParam`, `queryParam`, `header`, `body(String)`, `body(T, MediaWriter<T>)`, `exchange()` / `send(MediaReader<T>)` / `send()`.
*   `HttpClientResponse<T>`: `status()`, `header(String)`, `headers()`, `body()`, `problemDetail()` (for RFC 9457 error responses).
*   `HttpClientException`: unchecked exception thrown on 4xx/5xx or transport failure, carrying HTTP `status` and optional parsed `ProblemDetail`.

### 3. Declarative AOT Client (`@HttpClient`)
```java
@HttpClient(configPrefix = "services.inventory")
public interface InventoryClient {

  @Get("/items/{id}")
  @Json
  Optional<InventoryItem> findItem(@PathParam("id") String id);

  @Post("/items/{id}/reserve")
  @Json
  Reservation reserve(@PathParam("id") String id, @Body ReserveRequest request);
}
```
*   Generates `InventoryClient_HttpClientImpl(KestrelHttpClient)` (or creates `KestrelHttpClient.fromConfig(startupConfig, "services.inventory")`), wired as a singleton bean and mockable via `@MockBean InventoryClient` in `@KestrelAotTest`.

## Implementation Plan
1.  Add `kestrel-features-http-client` with `KestrelHttpClient`, `HttpClientConfig`, `HttpClientRequest`, `HttpClientResponse`, `HttpClientException`, and virtual-thread + `TraceContext` tests.
2.  Add `kestrel-aot-features-http-client-api` (`@HttpClient`) and `kestrel-aot-features-http-client` (`HttpClientAotExtension`, `HttpClientClassGenerator`, compile-testing suite).
3.  Demonstrate downstream HTTP calls in `kestrel-example` and `kestrel-aot-example` and verify all quality gates (`>= 90%` line coverage, ArchUnit, NullAway).
