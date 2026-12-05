package io.kestrel.example.aot;

import java.util.List;

import io.kestrel.Response;
import io.kestrel.aot.annotations.Body;
import io.kestrel.aot.annotations.CacheControl;
import io.kestrel.aot.annotations.Compress;
import io.kestrel.aot.annotations.Get;
import io.kestrel.aot.annotations.Named;
import io.kestrel.aot.annotations.Path;
import io.kestrel.aot.annotations.PathParam;
import io.kestrel.aot.annotations.Post;
import io.kestrel.aot.idempotency.Idempotent;
import io.kestrel.aot.ratelimit.RateLimit;
import io.kestrel.aot.validation.Valid;
import io.kestrel.cache.Cache;
import io.kestrel.jdbc.Database;
import io.kestrel.json.Json;
import io.kestrel.media.json.JsonCodec;
import io.kestrel.outbox.Outbox;

/**
 * AOT showcase controller composing caching, HTTP compression, ETag caching, rate limiting,
 * idempotency, transactional outbox, and message bus consumption.
 */
@Path("/showcase")
public class ShowcaseRoutes {

  private static final JsonCodec<ShowcaseEvent> EVENT_CODEC = JsonCodec.of(ShowcaseEvent.class);

  private final Cache<String, String> cache;
  private final Outbox outbox;
  private final Database database;
  private final ShowcaseEventsHandler eventsHandler;

  public ShowcaseRoutes(
      @Named("showcase") Cache<String, String> cache,
      Outbox outbox,
      Database database,
      ShowcaseEventsHandler eventsHandler) {
    this.cache = cache;
    this.outbox = outbox;
    this.database = database;
    this.eventsHandler = eventsHandler;
  }

  @Get("/cached/{key}")
  @Compress(minBytes = 64)
  @CacheControl(maxAge = "PT1M", isPublic = true, etag = true)
  public String cached(@PathParam("key") String key) {
    return cache.get(key, () -> "computed-" + key + "-" + "k".repeat(120));
  }

  @Get("/limited")
  @RateLimit(requests = 3, per = "PT1M")
  public String limited() {
    return "ok";
  }

  @Post("/orders")
  @Idempotent(ttl = "PT5M", required = true)
  @Json
  public Response<ShowcaseEvent> createOrder(@Valid @Body CreateOrderRequest request) {
    ShowcaseEvent event = new ShowcaseEvent(request.orderId(), request.item());
    database.inTransaction(
        () ->
            outbox.appendJson("showcase.created", "Order", request.orderId(), event, EVENT_CODEC));
    return Response.status(201).body(event);
  }

  @Get("/events")
  @Json
  public List<ShowcaseEvent> events() {
    return eventsHandler.consumedEvents();
  }
}
