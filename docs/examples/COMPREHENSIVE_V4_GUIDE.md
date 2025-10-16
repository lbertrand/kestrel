# Kestrel v4: Comprehensive Comparison (Programmatic vs AOT)

This guide demonstrates how to build and test a complex **Order Management API** using the current state of Kestrel (Phase 4).

## The Scenario
We are building an API to manage E-Commerce Orders.
*   **Domain**: `Order` (ID, Customer, Total), `CreateOrderRequest` (Items).
*   **Features**:
    *   Create Order (POST with JSON body).
    *   Get Order by ID (GET with Path Param).
    *   JSON Serialization/Deserialization.

## 1. The Domain Model (Shared)
These records are used by both implementations. Note that for AOT, we usually rely on the underlying JSON library (Avaje) to handle the DTOs, but Kestrel AOT handles the wiring.

```java
package com.example.domain;

public record Order(String id, String customerId, double total) {}

public record CreateOrderRequest(String customerId, List<String> items) {}
```

---

## 2. Programmatic Implementation
*   **Philosophy**: Explicit control. You wire everything yourself.
*   **Pros**: No magic, total visibility, runtime dynamic.
*   **Cons**: Verbose manual routing.

```java
package com.example.prog;

import io.kestrel.Router;
import io.kestrel.Kestrel;
import com.example.domain.Order;
import com.example.domain.CreateOrderRequest;

public class ProgrammaticApp {

    public static void main(String[] args) {
        var service = new OrderService(); // Dummy service

        // 1. Define Router
        Router router = new Router();
        // or var router = new Router();
        
        // 2. Start Server
        Kestrel.create()
            .route(router -> {
                // GET /orders/{id}
                router.get("/orders/{id}", (req, res) -> {
                    String id = req.pathParam("id").orElseThrow();
                    Order order = service.findById(id);
                    
                    if (order != null) {
                        // Kestrel automatically discovers installed MediaSupport 
                        // (e.g. kestrel-media-json) to handle the object.
                        res.ok(order);
                    } else {
                        res.notFound();
                    }
                });

                // POST /orders
                router.post("/orders", (req, res) -> {
                    // Automatic body reading using discovered MediaSupport
                    var createReq = req.body(CreateOrderRequest.class);
                    Order newOrder = service.create(createReq);

                    res.created(newOrder);
                });
            })
            .build()
            .start();
    }
}
```

---

## 3. AOT Implementation
*   **Philosophy**: Declarative. You describe *what*, the compiler generates the *how*.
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
        // @Body triggers JSON deserialization for the parameter
        // Return value triggers JSON serialization with 201 Created (default for POST)
        return service.create(request);
    }
}
```

### What Kestrel AOT Generates (Behind the Scenes)
The compiler generates a `RouteProvider` that is optimized for performance. It eliminates the runtime lookup of media handlers by directly invoking generated adapters.

```java
// Generated: OrderController_RouteProvider.java
public final class OrderController_RouteProvider implements RouteProvider {
  // Direct, static reference to pre-compiled JSON adapter
  private static final JsonType<Order> ORDER_ADAPTER = 
      AotJsonRuntime.type(Order.class);

  @Override
  public void configure(Router router) {
    var controller = new OrderController();
    router.get("/orders/{id}", (req, res) -> {
      // Direct extraction and direct adapter invocation
      String id = req.pathParam("id");
      var result = controller.getOrder(id);
      
      res.header(HttpHeaderNames.CONTENT_TYPE, MimeTypes.APPLICATION_JSON);
      ORDER_ADAPTER.toJson(result, res.outputStream());
    });
  }
}
```

---

## 4. Testing Comparison

Both approaches use the same `KestrelClient` for high-level integration testing.

### Programmatic Test (`kestrel-testing`)

```java
package com.example.prog;

import io.kestrel.Kestrel;
import io.kestrel.testing.KestrelApp;
import io.kestrel.testing.KestrelClient;
import io.kestrel.testing.KestrelTest;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

@KestrelTest
class ProgrammaticAppTest {

    // 1. Define the app factory method
    @KestrelApp
    static Kestrel app() {
        return Kestrel.create()
            .route(r -> {
                 // Define routes or delegate to app logic
                 // r.get("/orders/{id}", ...);
            })
            .build();
    }

    @Test
    void testGetOrder(KestrelClient client) {
        client.get("/orders/123").exchange()
              .expectStatus(200)
              .expectBody(Order.class)
              .satisfies(order -> assertThat(order.id()).isEqualTo("123"));
    }
}
```

### AOT Test (`kestrel-aot-testing`)

The AOT test uses `AotAppProvider` to automatically find the generated code, mimicking how the real application starts.

```java
package com.example.aot;

import io.kestrel.testing.KestrelClient;
import io.kestrel.testing.KestrelTest;
import io.kestrel.aot.testing.AotAppProvider;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

// 1. Point to the controller class. The extension finds the generated RouteProvider.
@KestrelTest(AotAppProvider.class) 
class OrderControllerTest {

    @Test
    void testGetOrder(KestrelClient client) {
        client.get("/orders/123").exchange()
              .expectStatus(200);
    }
    
    @Test
    void testCreateOrder(KestrelClient client) {
        var req = new CreateOrderRequest("cust1", List.of("itemA"));
        
        client.post("/orders")
              .body(req) // Client handles JSON serialization automatically
              .exchange()
              .expectStatus(201)
              .expectBody(Order.class)
              .satisfies(order -> assertThat(order.customerId()).isEqualTo("cust1"));
    }
}
```

## Summary

| Feature | Programmatic | AOT |
| :--- | :--- | :--- |
| **Routing** | Manual `new Router().get(...)` or lambda | Annotations `@Get(...)` |
| **Parameters** | Manual `req.pathParam(...)` | Annotations `@PathParam` |
| **JSON Serialization** | Registry-based (Runtime) | **Direct Call (Compile-time)** |
| **Overhead** | Minimal (Lookup) | **Zero (Direct Invocation)** |
| **Verbosity** | Moderate | Low |