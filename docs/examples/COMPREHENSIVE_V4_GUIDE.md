# Kestrel: Comprehensive Comparison (Programmatic vs AOT)

This guide demonstrates how to build and test a complex **Order Management API** using Kestrel's unified zero-reflection `MediaCodec<T>` architecture (Phase 14) and Phase 6 ergonomics (global exception mapping, return-style `Response<T>` handlers, `Kestrel.run()`, composable `@StaticFiles`, and `@KestrelAotTest`).

## The Scenario
We are building an API to manage E-Commerce Orders.
*   **Domain**: `Order` (ID, Customer, Total), `CreateOrderRequest` (Items), `ErrorResponse` (Message), `OrderNotFoundException`.
*   **Features**:
    *   Create Order (`POST /orders` returning `202 Accepted` with `Response<T>` + custom header, or `ResultHandler` / `Optional`).
    *   Get Order by ID (`GET /orders/{id}`, throwing `OrderNotFoundException` mapped globally to `404` JSON).
    *   Static Web Assets (`/`).
    *   Zero-reflection JSON Serialization/Deserialization and bootstrap.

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

@Json
public record ErrorResponse(String message) {}

public final class OrderNotFoundException extends RuntimeException {
    public OrderNotFoundException(String id) {
        super("Order " + id + " not found");
    }
}
```

---

## 2. Programmatic Implementation
*   **Philosophy**: Explicit control. You wire everything yourself with zero magic and zero runtime reflection.
*   **Pros**: Total visibility, explicit codec wiring, identical runtime efficiency to AOT.
*   **Cons**: More manual routing and codec declarations.

```java
package com.example.prog;

import io.kestrel.Kestrel;
import io.kestrel.Response;
import io.kestrel.media.MediaCodec;
import io.kestrel.media.json.JsonCodec;
import io.kestrel.staticfiles.StaticFiles;
import com.example.domain.CreateOrderRequest;
import com.example.domain.ErrorResponse;
import com.example.domain.Order;
import com.example.domain.OrderNotFoundException;

public class ProgrammaticApp {

    private static final MediaCodec<Order> ORDER_CODEC = JsonCodec.of(Order.class);
    private static final MediaCodec<CreateOrderRequest> CREATE_ORDER_CODEC =
        JsonCodec.of(CreateOrderRequest.class);
    private static final MediaCodec<ErrorResponse> ERROR_CODEC = JsonCodec.of(ErrorResponse.class);

    public static void main(String[] args) {
        var service = new OrderService(); // Dummy service

        Kestrel.create()
            .feature(StaticFiles.fromClasspath("static").at("/"))
            .exception(
                OrderNotFoundException.class,
                (ex, req, res) -> res.notFound(new ErrorResponse(ex.getMessage()), ERROR_CODEC))
            .routes(router -> {
                // GET /orders/{id} (explicit-codec ResultHandler: 200 OK or throws 404)
                router.get("/orders/{id}", ORDER_CODEC, req -> {
                    String id = req.pathParam("id").orElseThrow();
                    Order order = service.findById(id);
                    if (order == null) {
                        throw new OrderNotFoundException(id);
                    }
                    return order;
                });

                // POST /orders (return-style Response<Order> with custom status + header)
                router.post("/orders", req -> {
                    var createReq = req.body(CREATE_ORDER_CODEC);
                    Order newOrder = service.create(createReq);

                    return Response.status(202)
                        .header("X-Order-ID", newOrder.id())
                        .body(newOrder, ORDER_CODEC);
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

import static io.kestrel.Kestrel.run;

import io.kestrel.Response;
import io.kestrel.aot.annotations.*;
import io.kestrel.aot.staticfiles.StaticFiles;
import io.kestrel.json.Json; // The Media Marker
import com.example.domain.CreateOrderRequest;
import com.example.domain.ErrorResponse;
import com.example.domain.Order;
import com.example.domain.OrderNotFoundException;

@Kestrel
@StaticFiles(location = "static", context = "/")
public class AotApp {
    public static void main(String[] args) {
        run(args); // Discovers generated AotApp_AotApplication directly
    }
}

@Path("/orders")
@Json // Applies JSON media generator to all methods
public class OrderController {

    private final OrderService service = new OrderService();

    @Get("/{id}")
    public Order getOrder(@PathParam("id") String id) {
        // Return type 'Order' implies 200 OK + JSON body (due to @Json)
        Order order = service.findById(id);
        if (order == null) {
            throw new OrderNotFoundException(id);
        }
        return order;
    }

    @Post
    public Response<Order> createOrder(@Body CreateOrderRequest request) {
        // @Body triggers JSON deserialization via a generated MediaCodec<CreateOrderRequest>
        // Response<Order> unwraps to status, headers, and ORDER_ADAPTER at compile time
        Order created = service.create(request);
        return Response.status(202).header("X-Order-ID", created.id()).body(created);
    }
}

public class GlobalExceptionHandlers {

    @ExceptionHandler(status = 404)
    @Json
    public ErrorResponse onOrderNotFound(OrderNotFoundException ex) {
        return new ErrorResponse(ex.getMessage());
    }
}
```

### What Kestrel AOT Generates (Behind the Scenes)
The compiler generates:
1. A `RouteProvider` containing static `MediaCodec<T>` fields and direct programmatic `KestrelRequest` / `KestrelResponse` calls,
2. A single `KestrelGeneratedExceptionMapper` compiled into a Java 25 pattern-matching `switch`, and
3. A `KestrelApplication` bootstrap wiring features, routes, and exception mappers with direct constructors:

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
    router.post("/orders", (req, res) -> {
      var request = req.body(CREATE_ORDER_REQUEST_ADAPTER);
      var response = controller.createOrder(request);
      res.status(response.status());
      response.headers().forEach(res::header);
      if (response.body() != null) {
        res.send(response.body(), ORDER_ADAPTER);
      } else {
        res.send();
      }
    });
  }
}

// Generated: AotApp_AotApplication.java
public final class AotApp_AotApplication implements KestrelApplication {
  @Override
  public Kestrel createApp() {
    var builder = Kestrel.create();
    builder.exceptionMapper(new KestrelGeneratedExceptionMapper());
    builder.routes(new OrderController_RouteProvider());
    builder.feature(StaticFiles.fromClasspath("static").at("/"));
    return builder.build();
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
              .expectBody(ORDER_CODEC)
              .get();
        assertThat(order.id()).isEqualTo("123");
    }
}
```

### AOT Test (`kestrel-aot-testing`)

The AOT test uses `@KestrelAotTest` (meta-annotated with `@KestrelTest(provider = AotAppProvider.class)`) to boot the generated `KestrelApplication`, mimicking how `Kestrel.run(args)` starts the production app.

```java
package com.example.aot;

import io.kestrel.media.json.JsonCodec;
import io.kestrel.testing.KestrelClient;
import io.kestrel.aot.testing.KestrelAotTest;
import com.example.domain.Order;
import com.example.domain.CreateOrderRequest;
import com.example.domain.ErrorResponse;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

// 1. Automatically delegates to generated AotApp_AotApplication via AotAppProvider
@KestrelAotTest
class OrderControllerTest {

    private static final JsonCodec<Order> ORDER_CODEC = JsonCodec.of(Order.class);
    private static final JsonCodec<CreateOrderRequest> CREATE_ORDER_CODEC =
        JsonCodec.of(CreateOrderRequest.class);
    private static final JsonCodec<ErrorResponse> ERROR_CODEC = JsonCodec.of(ErrorResponse.class);

    @Test
    void testMissingOrderReturns404(KestrelClient client) {
        client.get("/orders/missing").exchange()
              .expectStatus(404)
              .expectBody(ERROR_CODEC)
              .satisfies(err -> assertThat(err.message()).isEqualTo("Order missing not found"));
    }

    @Test
    void testCreateOrder(KestrelClient client) {
        var req = new CreateOrderRequest("cust1", List.of("itemA"));

        var created = client.post("/orders")
              .body(req, CREATE_ORDER_CODEC)
              .exchange()
              .expectStatus(202)
              .expectHeader("X-Order-ID", "1")
              .expectBody(ORDER_CODEC)
              .get();
        assertThat(created.customerId()).isEqualTo("cust1");
    }
}
```

## Summary

| Feature | Programmatic | AOT |
| :--- | :--- | :--- |
| **Routing** | Explicit `.routes(r -> ...)` lambdas | Annotations `@Get(...)` |
| **Return Handlers** | `Response<T>` / 3-arg `ResultHandler<T>` | POJO / `Optional<T>` / `Response<T>` |
| **Exceptions** | `.exception(Type, (ex, req, res) -> ...)` | `@ExceptionHandler` (Java 25 `switch`) |
| **Features** | `.feature(StaticFiles.fromClasspath(...))` | `@StaticFiles(...)` on `@Kestrel` |
| **Bootstrap** | `Kestrel.create()...build().start()` | `Kestrel.run(args)` → `*_AotApplication` |
| **JSON Serialization** | **Zero-Reflection `MediaCodec<T>`** | **Zero-Reflection `MediaCodec<T>` (Generated)** |
| **Integration Testing** | `@KestrelTest` + `@KestrelApp` / Provider | `@KestrelAotTest` |