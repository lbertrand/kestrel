package io.kestrel.example;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import io.kestrel.KestrelBuilder;
import io.kestrel.Response;
import io.kestrel.cache.Cache;
import io.kestrel.http.CacheControl;
import io.kestrel.http.CompressionFilter;
import io.kestrel.http.ConditionalGetFilter;
import io.kestrel.idempotency.IdempotencyFilter;
import io.kestrel.idempotency.InMemoryIdempotencyStore;
import io.kestrel.jdbc.Database;
import io.kestrel.json.Json;
import io.kestrel.locks.InMemoryLockManager;
import io.kestrel.locks.LockManager;
import io.kestrel.media.json.JsonCodec;
import io.kestrel.messaging.InMemoryMessageBus;
import io.kestrel.messaging.OutboxMessageBridge;
import io.kestrel.outbox.Outbox;
import io.kestrel.outbox.OutboxRelay;
import io.kestrel.ratelimit.RateLimiter;
import io.kestrel.scheduling.Scheduler;
import io.kestrel.validation.Validation;
import io.kestrel.validation.Validator;
import io.kestrel.websocket.WebSocketCloseReason;
import io.kestrel.websocket.WebSocketEndpoint;
import io.kestrel.websocket.WebSocketRooms;
import io.kestrel.websocket.WebSocketSession;
import io.kestrel.websocket.WebSockets;

/**
 * Programmatic showcase wiring caching, compression, conditional ETag caching, rate limiting,
 * idempotency, transactional outbox + message bus relay, distributed locks + scheduling, and
 * virtual-thread WebSockets with zero AOT processors.
 */
public final class ShowcaseRoutes {

  @Json
  public record ShowcaseEvent(String id, String payload) {}

  @Json
  public record CreateOrderRequest(String orderId, String item) {}

  public static final JsonCodec<ShowcaseEvent> EVENT_CODEC = JsonCodec.of(ShowcaseEvent.class);
  public static final JsonCodec<List<ShowcaseEvent>> EVENT_LIST_CODEC =
      JsonCodec.listOf(ShowcaseEvent.class);
  public static final JsonCodec<CreateOrderRequest> ORDER_REQ_CODEC =
      JsonCodec.of(CreateOrderRequest.class);

  private static final Validator<CreateOrderRequest> ORDER_VALIDATOR =
      Validation.of(
          (req, ctx) -> ctx.notBlank("orderId", req.orderId()).notBlank("item", req.item()));

  private ShowcaseRoutes() {}

  public static void wire(KestrelBuilder builder, Database database) {
    Cache<String, String> cache =
        Cache.<String, String>builder("showcase").maxSize(256).ttl(Duration.ofMinutes(5)).build();
    RateLimiter rateLimiter =
        RateLimiter.builder().permits(3).period(Duration.ofMinutes(1)).build();
    InMemoryIdempotencyStore idempotencyStore = InMemoryIdempotencyStore.builder().build();
    Outbox outbox = Outbox.create(database);
    InMemoryMessageBus bus = InMemoryMessageBus.create();
    CopyOnWriteArrayList<ShowcaseEvent> consumedEvents = new CopyOnWriteArrayList<>();
    bus.subscribe(
        "showcase.events",
        msg ->
            consumedEvents.add(EVENT_CODEC.read(new java.io.ByteArrayInputStream(msg.payload()))));

    OutboxRelay relay =
        OutboxRelay.builder(
                database, OutboxMessageBridge.toDispatcher(bus, ignored -> "showcase.events"))
            .pollInterval(Duration.ofMillis(100))
            .build();
    Scheduler scheduler = createScheduler();
    WebSockets webSockets = createWebSockets();

    builder
        .addComponent(cache)
        .addComponent(bus)
        .addComponent(relay)
        .addComponent(scheduler)
        .feature(webSockets)
        .exceptionMapper(RateLimiter.exceptionMapper())
        .filter(
            CompressionFilter.builder()
                .forRoute("GET", "/showcase/cached/{key}")
                .minResponseBytes(64)
                .build())
        .filter(
            ConditionalGetFilter.builder()
                .forRoute("GET", "/showcase/cached/{key}")
                .cacheControl(CacheControl.publicMaxAge(Duration.ofMinutes(1)))
                .etag(true)
                .build())
        .filter("/showcase/limited", RateLimiter.filter(rateLimiter))
        .filter(
            IdempotencyFilter.builder(idempotencyStore)
                .forRoute("POST", "/showcase/orders")
                .required(true)
                .ttl(Duration.ofMinutes(5))
                .build());
    registerRoutes(builder, database, cache, outbox, consumedEvents);
  }

  private static Scheduler createScheduler() {
    LockManager lockManager = InMemoryLockManager.create();
    AtomicInteger maintenanceTicks = new AtomicInteger();
    return Scheduler.builder()
        .task(
            "showcase-maintenance",
            task ->
                task.every(Duration.ofHours(1))
                    .run(
                        () ->
                            lockManager.tryWithLockVoid(
                                "showcase-maintenance-lock",
                                Duration.ofSeconds(30),
                                maintenanceTicks::incrementAndGet)))
        .build();
  }

  private static WebSockets createWebSockets() {
    WebSocketRooms rooms = WebSocketRooms.create();
    return WebSockets.builder()
        .endpoint(
            "/ws/showcase/{room}",
            new WebSocketEndpoint() {
              @Override
              public void onOpen(WebSocketSession session) {
                String room = session.pathParam("room").orElse("default");
                rooms.join(room, session);
                session.sendText("joined:" + room);
              }

              @Override
              public void onText(WebSocketSession session, String message) {
                session.sendText("echo:" + message);
              }

              @Override
              public void onClose(WebSocketSession session, WebSocketCloseReason reason) {
                rooms.leaveAll(session);
              }
            })
        .build();
  }

  private static void registerRoutes(
      KestrelBuilder builder,
      Database database,
      Cache<String, String> cache,
      Outbox outbox,
      CopyOnWriteArrayList<ShowcaseEvent> consumedEvents) {
    builder.routes(
        r ->
            r.group(
                "/showcase",
                g -> {
                  g.get(
                      "/cached/{key}",
                      (req, res) -> {
                        String key = req.pathParam("key").orElse("default");
                        String value =
                            cache.get(key, () -> "computed-" + key + "-" + "k".repeat(120));
                        res.ok(value);
                      });
                  g.get("/limited", (req, res) -> res.ok("ok"));
                  g.post(
                      "/orders",
                      req -> {
                        CreateOrderRequest order =
                            ORDER_VALIDATOR.validateOrThrow(req.body(ORDER_REQ_CODEC));
                        ShowcaseEvent event = new ShowcaseEvent(order.orderId(), order.item());
                        database.inTransaction(
                            () ->
                                outbox.appendJson(
                                    "showcase.created",
                                    "Order",
                                    order.orderId(),
                                    event,
                                    EVENT_CODEC));
                        return Response.status(201).body(event, EVENT_CODEC);
                      });
                  g.get(
                      "/events",
                      (req, res) -> res.ok(List.copyOf(consumedEvents), EVENT_LIST_CODEC));
                }));
  }
}
