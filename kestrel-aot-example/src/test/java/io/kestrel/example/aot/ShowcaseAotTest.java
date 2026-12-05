package io.kestrel.example.aot;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import io.kestrel.aot.testing.KestrelAotTest;
import io.kestrel.media.json.JsonCodec;
import io.kestrel.testing.KestrelClient;
import io.kestrel.testing.KestrelClientResponse;

import io.helidon.webclient.websocket.WsClient;
import io.helidon.websocket.WsListener;
import io.helidon.websocket.WsSession;
import org.junit.jupiter.api.Test;

@KestrelAotTest
class ShowcaseAotTest {

  private static final JsonCodec<ShowcaseEvent> EVENT_CODEC = JsonCodec.of(ShowcaseEvent.class);
  private static final JsonCodec<List<ShowcaseEvent>> EVENT_LIST_CODEC =
      JsonCodec.listOf(ShowcaseEvent.class);

  @Test
  void exercisesCacheCompressionEtagAndRateLimit(KestrelClient client) {
    KestrelClientResponse first =
        client
            .get("/showcase/cached/alpha")
            .header("Accept-Encoding", "gzip")
            .exchange()
            .expectStatus(200)
            .expectHeader("Cache-Control", "public, max-age=60")
            .expectHeader("Content-Encoding", "gzip");
    String etag = first.header("ETag").orElseThrow();

    client.get("/showcase/cached/alpha").header("If-None-Match", etag).exchange().expectStatus(304);

    for (int i = 0; i < 3; i++) {
      client.get("/showcase/limited").exchange().expectStatus(200).expectBody().isEqualTo("ok");
    }
    client.get("/showcase/limited").exchange().expectStatus(429);
  }

  @Test
  void exercisesIdempotencyOutboxAndMessageListener(KestrelClient client) throws Exception {
    // Missing Idempotency-Key -> 400
    client
        .post("/showcase/orders")
        .body("{\"orderId\":\"o-1\",\"item\":\"coffee\"}")
        .exchange()
        .expectStatus(400);

    // Valid order -> 201, replay -> 201 + Idempotency-Replayed: true, mismatch -> 422
    client
        .post("/showcase/orders")
        .header("Idempotency-Key", "idem-1")
        .body("{\"orderId\":\"o-1\",\"item\":\"coffee\"}")
        .exchange()
        .expectStatus(201)
        .expectBody(EVENT_CODEC)
        .satisfies(ev -> assertThat(ev.id()).isEqualTo("o-1"));

    client
        .post("/showcase/orders")
        .header("Idempotency-Key", "idem-1")
        .body("{\"orderId\":\"o-1\",\"item\":\"coffee\"}")
        .exchange()
        .expectStatus(201)
        .expectHeader("Idempotency-Replayed", "true");

    client
        .post("/showcase/orders")
        .header("Idempotency-Key", "idem-1")
        .body("{\"orderId\":\"o-1\",\"item\":\"tea\"}")
        .exchange()
        .expectStatus(422);

    // Wait for OutboxRelay -> @OutboxHandler -> InMemoryMessageBus -> @MessageListener
    long deadline = System.currentTimeMillis() + 5000;
    List<ShowcaseEvent> events = List.of();
    while (System.currentTimeMillis() < deadline) {
      events =
          client
              .get("/showcase/events")
              .exchange()
              .expectStatus(200)
              .expectBodyList(EVENT_LIST_CODEC)
              .get();
      if (!events.isEmpty()) {
        break;
      }
      Thread.sleep(30);
    }
    assertThat(events).anyMatch(e -> "o-1".equals(e.id()) && "coffee".equals(e.payload()));
  }

  @Test
  void exercisesWebSocketEndpoint(KestrelClient client) throws Exception {
    List<String> received = new CopyOnWriteArrayList<>();
    CountDownLatch latch = new CountDownLatch(2);
    AtomicReference<WsSession> sessionRef = new AtomicReference<>();

    WsClient wsClient = WsClient.create();
    wsClient.connect(
        URI.create("ws://localhost:" + client.port() + "/ws/showcase/alpha"),
        new WsListener() {
          @Override
          public void onOpen(WsSession session) {
            sessionRef.set(session);
          }

          @Override
          public void onMessage(WsSession session, String text, boolean last) {
            received.add(text);
            if ("joined:alpha".equals(text)) {
              session.send("ping", true);
            }
            latch.countDown();
          }
        });

    assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
    assertThat(received).containsExactly("joined:alpha", "echo:ping");
    sessionRef.get().close(1000, "done");
  }
}
