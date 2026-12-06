package io.kestrel.example.aot;

import java.util.concurrent.atomic.AtomicInteger;

import io.kestrel.Response;
import io.kestrel.aot.annotations.Body;
import io.kestrel.aot.annotations.Bulkhead;
import io.kestrel.aot.annotations.CacheControl;
import io.kestrel.aot.annotations.Get;
import io.kestrel.aot.annotations.Path;
import io.kestrel.aot.annotations.PathParam;
import io.kestrel.aot.annotations.Post;
import io.kestrel.aot.idempotency.Idempotent;
import io.kestrel.aot.ratelimit.RateLimit;
import io.kestrel.aot.security.Authenticated;
import io.kestrel.aot.validation.Valid;
import io.kestrel.json.Json;
import io.kestrel.security.Principal;

/**
 * Controller exercising multi-feature AOT composition across security, rate limiting, idempotency,
 * bulkhead isolation, validation, and conditional cache control.
 */
@Path("/composed")
public class ComposedRoutes {

  private static final AtomicInteger EXECUTION_COUNT = new AtomicInteger();

  static void resetExecutionCount() {
    EXECUTION_COUNT.set(0);
  }

  static int executionCount() {
    return EXECUTION_COUNT.get();
  }

  /**
   * Creates an order protected by authentication, rate limiting, idempotency, bulkhead, and DTO
   * validation.
   */
  @Post("/orders")
  @Authenticated
  @RateLimit(requests = 5, per = "PT1M")
  @Idempotent(ttl = "PT5M", required = true)
  @Bulkhead(maxConcurrent = 4)
  @Json
  public Response<ShowcaseEvent> createComposedOrder(
      Principal principal, @Valid @Body CreateOrderRequest request) {
    EXECUTION_COUNT.incrementAndGet();
    return Response.status(201)
        .body(new ShowcaseEvent(request.orderId(), principal.subject() + ":" + request.item()));
  }

  /** Returns an item with cache headers applied only for 2xx responses. */
  @Get("/items/{id}")
  @CacheControl(maxAge = "PT1M", isPublic = true)
  public Response<String> getItem(@PathParam("id") String id) {
    if ("missing".equals(id)) {
      return Response.status(404).body("missing");
    }
    return Response.ok("found:" + id);
  }
}
