# Kestrel: Comprehensive Comparison (Programmatic vs AOT)

This guide demonstrates how to build and test a complex **Order Management API** using Kestrel's unified zero-reflection `MediaCodec<T>` architecture (Phase 14).

## The Scenario
We are building an API to manage E-Commerce Orders.
*   **Domain**: `Order` (ID, Customer, Total), `CreateOrderRequest` (Items).
*   **Features**:
    *   Create Order (POST with JSON body).
    *   Get Order by ID (GET with Path Param).
    *   Zero-reflection JSON Serialization/Deserialization.

## 1. The Domain Model (Shared)
These records are used by both implementations. Annotating DTOs with `@io.kestrel.json.Json` allows Kestrel's compile-time processor to generate reflection-free adapters without exposing underlying implementation annotations.

```java
package com.example.domain;

import io.kestrel.json.Json;
import java.util.List;

@Json
public record Order(String id, String customerId, double total) {}

@Json
public record CreateOrderRequest(String customerId, List<String> items) {}
```

---

## 2. Programmatic Implementation
*   **Philosophy**: Explicit control. You wire everything yourself with zero magic and zero runtime reflection.
*   **Pros**: Total visibility, explicit codec wiring, identical runtime efficiency to AOT.
*   **Cons**: More manual routing and codec declarations.

```java
package com.example.prog;

import io.kestrel.Kestrel;
import io.kestrel.media.MediaCodec;
import io.kestrel.media.json.JsonCodec;
import com.example.domain.Order;
import com.example.domain.CreateOrderRequest;

public class ProgrammaticApp {

    private static final MediaCodec<Order> ORDER_CODEC = JsonCodec.of(Order.class);
    private static final MediaCodec<CreateOrderRequest> CREATE_ORDER_CODEC =
        JsonCodec.of(CreateOrderRequest.class);

    public static void main(String[] args) {
        var service = new OrderService(); // Dummy service

        Kestrel.create()
            .routes(router -> {
                // GET /orders/{id}
                router.get("/orders/{id}", (req, res) -> {
                    String id = req.pathParam("id").orElseThrow();
                    Order order = service.findById(id);

                    if (order != null) {
                        res.ok(order, ORDER_CODEC);
                    } else {
                        res.notFound();
                    }
                });

                // POST /orders
                router.post("/orders", (req, res) -> {
                    var createReq = req.body(CREATE_ORDER_CODEC);
                    Order newOrder = service.create(createReq);

                    res.created(newOrder, ORDER_CODEC);
                });
            })
            .build()
            .start();
    }
}
```

---

## 3. AOT Implementation
*   **Philosophy**: Declarative. You describe *what*, the compiler generates the exact same zero-reflection programmatic *how*.
*   **Pros**: Extremely concise, compile-time validation, zero runtime reflection/lookup overhead.
*   **Cons**: Requires annotation processing.

```java
package com.example.aot;

import io.kestrel.aot.annotations.*;
import io.kestrel.json.Json; // The Media Marker
import com.example.domain.Order;
import com.example.domain.CreateOrderRequest;

@Json // Applies JSON media generator to all methods
public class OrderController {

    private final OrderService service = new OrderService();

    @Get("/orders/{id}")
    public Order getOrder(@PathParam("id") String id) {
        // Return type 'Order' implies 200 OK + JSON body (due to @Json)
        return service.findById(id);
    }

    @Post("/orders")
    public Order createOrder(@Body CreateOrderRequest request) {
        // @Body triggers JSON deserialization via a generated MediaCodec<CreateOrderRequest>
        // Return value triggers JSON serialization with 201 Created
        return service.create(request);
    }
}
```

### What Kestrel AOT Generates (Behind the Scenes)
The compiler generates a `RouteProvider` containing static `MediaCodec<T>` fields and direct programmatic `KestrelRequest` / `KestrelResponse` calls—the exact code you would write by hand:

```java
// Generated: OrderController_RouteProvider.java
public final class OrderController_RouteProvider implements RouteProvider {
  private static final MediaCodec<Order> ORDER_ADAPTER =
      JsonCodec.of(Order.class);
  private static final MediaCodec<CreateOrderRequest> CREATE_ORDER_REQUEST_ADAPTER =
      JsonCodec.of(CreateOrderRequest.class);

  @Override
  public void configure(Router router) {
    var controller = new OrderController();
    router.get("/orders/{id}", (req, res) -> {
      String id = req.pathParam("id").orElseThrow();
      res.status(200);
      res.send(controller.getOrder(id), ORDER_ADAPTER);
    });
  }
}
```

---

## 4. Testing Comparison

Both approaches use `KestrelClient` with explicit `MediaWriter<T>` / `MediaReader<T>` codecs for zero-reflection integration testing.

### Programmatic Test (`kestrel-testing`)

```java
package com.example.prog;

import io.kestrel.Kestrel;
import io.kestrel.media.json.JsonCodec;
import io.kestrel.testing.KestrelApp;
import io.kestrel.testing.KestrelClient;
import io.kestrel.testing.KestrelTest;
import com.example.domain.Order;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

@KestrelTest
class ProgrammaticAppTest {

    private static final JsonCodec<Order> ORDER_CODEC = JsonCodec.of(Order.class);

    // 1. Define the app factory method
    @KestrelApp
    static Kestrel app() {
        return Kestrel.create()
            .routes(r -> {
                 // Define routes or delegate to app logic
                 // r.get("/orders/{id}", ...);
            })
            .build();
    }

    @Test
    void testGetOrder(KestrelClient client) {
        var order = client.get("/orders/123").exchange()
              .expectStatus(200)
              .expectBody(ORDER_CODEC);
        assertThat(order.id()).isEqualTo("123");
    }
}
```

### AOT Test (`kestrel-aot-testing`)

The AOT test uses `AotAppProvider` to automatically find the generated code, mimicking how the real application starts.

```java
package com.example.aot;

import io.kestrel.media.json.JsonCodec;
import io.kestrel.testing.KestrelClient;
import io.kestrel.testing.KestrelTest;
import io.kestrel.aot.testing.AotAppProvider;
import com.example.domain.Order;
import com.example.domain.CreateOrderRequest;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

// 1. Point to AotAppProvider. The extension discovers generated RouteProviders.
@KestrelTest(AotAppProvider.class) 
class OrderControllerTest {

    private static final JsonCodec<Order> ORDER_CODEC = JsonCodec.of(Order.class);
    private static final JsonCodec<CreateOrderRequest> CREATE_ORDER_CODEC =
        JsonCodec.of(CreateOrderRequest.class);

    @Test
    void testGetOrder(KestrelClient client) {
        client.get("/orders/123").exchange()
              .expectStatus(200);
    }
    
    @Test
    void testCreateOrder(KestrelClient client) {
        var req = new CreateOrderRequest("cust1", List.of("itemA"));
        
        var created = client.post("/orders")
              .body(req, CREATE_ORDER_CODEC)
              .exchange()
              .expectStatus(201)
              .expectBody(ORDER_CODEC);
        assertThat(created.customerId()).isEqualTo("cust1");
    }
}
```

## Summary

| Feature | Programmatic | AOT |
| :--- | :--- | :--- |
| **Routing** | Explicit `.routes(r -> ...)` lambdas | Annotations `@Get(...)` |
| **Parameters** | Explicit `req.pathParam(...)` | Annotations `@PathParam` |
| **JSON Serialization** | **Zero-Reflection `MediaCodec<T>`** | **Zero-Reflection `MediaCodec<T>` (Generated)** |
| **Runtime Overhead** | **Zero (Direct Codec Call)** | **Zero (Generated Direct Codec Call)** |
| **Verbosity** | Explicit | Low |