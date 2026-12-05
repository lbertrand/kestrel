package io.kestrel.example;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import io.kestrel.example.ShowcaseRoutes.ShowcaseEvent;
import io.kestrel.testing.KestrelClient;
import io.kestrel.testing.KestrelClientResponse;
import io.kestrel.testing.KestrelTest;

import io.helidon.webclient.websocket.WsClient;
import io.helidon.websocket.WsListener;
import io.helidon.websocket.WsSession;
import org.junit.jupiter.api.Test;

@KestrelTest(provider = ExampleAppProvider.class)
class ShowcaseProgrammaticTest {

  @Test
  void exercisesProgrammaticCacheCompressionEtagAndRateLimit(KestrelClient client) {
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
  void exercisesProgrammaticIdempotencyOutboxAndMessaging(KestrelClient client) throws Exception {
    client
        .post("/showcase/orders")
        .body("{\"orderId\":\"p-1\",\"item\":\"espresso\"}")
        .exchange()
        .expectStatus(400);

    client
        .post("/showcase/orders")
        .header("Idempotency-Key", "p-idem-1")
        .body("{\"orderId\":\"p-1\",\"item\":\"espresso\"}")
        .exchange()
        .expectStatus(201)
        .expectBody(ShowcaseRoutes.EVENT_CODEC)
        .satisfies(ev -> assertThat(ev.id()).isEqualTo("p-1"));

    client
        .post("/showcase/orders")
        .header("Idempotency-Key", "p-idem-1")
        .body("{\"orderId\":\"p-1\",\"item\":\"espresso\"}")
        .exchange()
        .expectStatus(201)
        .expectHeader("Idempotency-Replayed", "true");

    client
        .post("/showcase/orders")
        .header("Idempotency-Key", "p-idem-1")
        .body("{\"orderId\":\"p-1\",\"item\":\"latte\"}")
        .exchange()
        .expectStatus(422);

    long deadline = System.currentTimeMillis() + 5000;
    List<ShowcaseEvent> events = List.of();
    while (System.currentTimeMillis() < deadline) {
      events =
          client
              .get("/showcase/events")
              .exchange()
              .expectStatus(200)
              .expectBodyList(ShowcaseRoutes.EVENT_LIST_CODEC)
              .get();
      if (!events.isEmpty()) {
        break;
      }
      Thread.sleep(30);
    }
    assertThat(events).anyMatch(e -> "p-1".equals(e.id()) && "espresso".equals(e.payload()));
  }

  @Test
  void exercisesProgrammaticWebSocketEndpoint(KestrelClient client) throws Exception {
    List<String> received = new CopyOnWriteArrayList<>();
    CountDownLatch latch = new CountDownLatch(2);
    AtomicReference<WsSession> sessionRef = new AtomicReference<>();

    WsClient wsClient = WsClient.create();
    wsClient.connect(
        URI.create("ws://localhost:" + client.port() + "/ws/showcase/beta"),
        new WsListener() {
          @Override
          public void onOpen(WsSession session) {
            sessionRef.set(session);
          }

          @Override
          public void onMessage(WsSession session, String text, boolean last) {
            received.add(text);
            if ("joined:beta".equals(text)) {
              session.send("pong", true);
            }
            latch.countDown();
          }
        });

    assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
    assertThat(received).containsExactly("joined:beta", "echo:pong");
    sessionRef.get().close(1000, "done");
  }
}
