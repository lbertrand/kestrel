# Feature: Developer Ergonomics (Part 1) - Filters & Testing

## Vision
The foundation of a great framework is its ability to handle cross-cutting concerns cleanly and its commitment to making integration testing a joy. Kestrel must provide a seamless experience for building and verifying complex applications without sacrificing its "Zero Reflection" core.

## Technical Rationale
Cross-cutting logic (Auth, Logging) should be decoupled from business handlers using an interceptor pattern. Testing shouldn't require complex manual setup; the framework should leverage its own AOT metadata to provide zero-config integration tests that run at native speed.

## Specification

### 1. Middleware / Interceptors
Uses a `FilterChain` pattern similar to Jakarta EE but optimized for virtual threads.
```java
Kestrel.create()
    .filter((req, res, chain) -> {
        var start = System.nanoTime();
        chain.next();
        logger.info("Request took {}ns", System.nanoTime() - start);
    })
    .routes(r -> {
        r.group("/admin", admin -> {
            admin.filter(new AuthFilter());
            admin.get("/dashboard", (req, res) -> res.ok());
        });
    });
```

### 2. Fluent Testing API
`KestrelClient` provides a high-level builder for building complex requests.
```java
client.get("/search")
    .queryParam("q", "kestrel")
    .header("X-App-Id", "test")
    .exchange()
    .expectStatus(200)
    .expectBody(new TypeReference<List<Product>>() {})
    .satisfies(list -> assertThat(list).isNotEmpty());
```

### 3. Simplified App Factory
`@KestrelTest` manages the server lifecycle automatically.
*   **Local Factory**:
    ```java
    @KestrelTest
    class MyTest {
        @KestrelApp
        static Kestrel setup() { return Kestrel.create()...build(); }
    }
    ```
*   **AOT Mode**: Zero configuration; automatically discovers generated `RouteProvider`s.

## Implementation Plan

### Phase 1: Core Filters
*   Implement `KestrelFilter` and `FilterChain` interfaces.
*   Update `Router` and `RouterTree` to support filter scoping and merging.
*   Refactor `HelidonKestrelHandlerAdapter` to initiate the chain execution.

### Phase 2: Testing Infrastructure
*   Implement fluent request builder in `KestrelClientRequest`.
*   Implement unified `expectBody()` overloads in `KestrelClientResponse` using `TypeReference`.
*   Refactor `KestrelTestExtension` to support `@KestrelApp` and automatic AOT discovery.