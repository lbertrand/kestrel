package com.acme.orders.notification;

import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import io.kestrel.Config;
import io.kestrel.ConfigRef;
import io.kestrel.HttpMethod;
import io.kestrel.Kestrel;
import io.kestrel.KestrelBuilder;
import io.kestrel.config.DynamicConfig;
import io.kestrel.cors.Cors;
import io.kestrel.http.SseEvent;
import io.kestrel.logging.KestrelLogging;
import io.kestrel.messaging.KafkaMessageConsumer;
import io.kestrel.messaging.Message;
import io.kestrel.messaging.MessagingConfig;
import io.kestrel.observability.HealthResult;
import io.kestrel.observability.Observability;
import io.kestrel.staticfiles.StaticFiles;
import io.kestrel.websocket.WebSocketCloseReason;
import io.kestrel.websocket.WebSocketEndpoint;
import io.kestrel.websocket.WebSocketRooms;
import io.kestrel.websocket.WebSocketSession;
import io.kestrel.websocket.WebSockets;

public class NotificationApp {

  public static void main(String[] args) {
    KestrelLogging.enableJson();
    app().start();
  }

  public static Kestrel app() {
    DynamicConfig config = DynamicConfig.create();
    ConfigRef<String> bannerRef =
        config.watch(
            "app.notifications",
            (cfg, prefix) -> cfg.prefixed(prefix).getString("banner").orElse("Live Order Feed"));

    CopyOnWriteArrayList<OrderNotification> history = new CopyOnWriteArrayList<>();
    CopyOnWriteArrayList<BlockingQueue<SseEvent>> sseClients = new CopyOnWriteArrayList<>();
    WebSocketRooms rooms = WebSocketRooms.create();

    KestrelBuilder builder =
        Kestrel.create()
            .config(config)
            .port(config.getInt("server.port").orElse(8083))
            .feature(StaticFiles.fromClasspath("static").at("/"))
            .feature(
                Cors.allowOrigins("*")
                    .allowMethods(HttpMethod.GET, HttpMethod.POST)
                    .allowHeaders("Content-Type"))
            .feature(
                Observability.defaults()
                    .readinessCheck(
                        "notifications",
                        () -> HealthResult.up(java.util.Map.of("received", history.size()))))
            .feature(
                WebSockets.builder()
                    .endpoint(
                        "/ws/orders",
                        new WebSocketEndpoint() {
                          @Override
                          public void onOpen(WebSocketSession session) {
                            rooms.join("orders", session);
                          }

                          @Override
                          public void onClose(
                              WebSocketSession session, WebSocketCloseReason reason) {
                            rooms.leaveAll(session);
                          }
                        })
                    .build())
            .routes(
                router -> {
                  router.get(
                      "/notifications",
                      (req, res) -> res.ok(List.copyOf(history), OrderNotification.LIST_WRITER));
                  router.post(
                      "/notifications/test",
                      (req, res) -> {
                        OrderNotification event = req.body(OrderNotification.CODEC);
                        publishEvent(event, history, rooms, sseClients);
                        res.status(202).send(event, OrderNotification.CODEC);
                      });
                  router.get(
                      "/notifications/stream",
                      (req, res) ->
                          res.sse(
                              emitter -> {
                                var queue = new LinkedBlockingQueue<SseEvent>(128);
                                sseClients.add(queue);
                                try {
                                  emitter.send(SseEvent.of("connected", ""));
                                  while (!emitter.isClosed() && !Thread.currentThread().isInterrupted()) {
                                    SseEvent next = queue.poll(15, TimeUnit.SECONDS);
                                    if (next != null) {
                                      emitter.send(next);
                                    } else {
                                      emitter.comment("keepalive");
                                    }
                                  }
                                } catch (InterruptedException ignored) {
                                  Thread.currentThread().interrupt();
                                } finally {
                                  sseClients.remove(queue);
                                }
                              }));
                  router.get("/config", (req, res) -> res.ok(bannerRef.get()));
                });

    config
        .getString("messaging.bootstrap-servers")
        .filter(s -> !s.isBlank())
        .ifPresent(
            servers -> {
              MessagingConfig msgCfg =
                  MessagingConfig.builder(servers).defaultGroupId("notification-service").build();
              KafkaMessageConsumer consumer =
                  KafkaMessageConsumer.builder(msgCfg)
                      .subscribe(
                          "orders.events",
                          msg -> onKafkaMessage(msg, history, rooms, sseClients))
                      .build();
              builder.addComponent(consumer);
            });

    return builder.build();
  }

  private static void onKafkaMessage(
      Message msg,
      CopyOnWriteArrayList<OrderNotification> history,
      WebSocketRooms rooms,
      CopyOnWriteArrayList<BlockingQueue<SseEvent>> sseClients) {
    try (var in = new java.io.ByteArrayInputStream(msg.payload())) {
      OrderNotification event = OrderNotification.CODEC.read(in);
      publishEvent(event, history, rooms, sseClients);
    } catch (Exception ex) {
      System.getLogger(NotificationApp.class.getName())
          .log(System.Logger.Level.WARNING, "Ignoring malformed order event", ex);
    }
  }

  private static void publishEvent(
      OrderNotification event,
      CopyOnWriteArrayList<OrderNotification> history,
      WebSocketRooms rooms,
      CopyOnWriteArrayList<BlockingQueue<SseEvent>> sseClients) {
    history.add(event);
    while (history.size() > 100) {
      history.removeFirst();
    }
    String json = event.toJson();
    rooms.broadcastText("orders", json);
    SseEvent sseEvent = SseEvent.builder(json).event("order.created").build();
    for (BlockingQueue<SseEvent> queue : sseClients) {
      queue.offer(sseEvent);
    }
  }
}
