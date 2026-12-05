package io.kestrel.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import io.kestrel.Kestrel;
import io.kestrel.TraceContext;
import io.kestrel.media.MediaWriter;
import io.kestrel.security.Principal;
import io.kestrel.security.SecurityContext;
import io.kestrel.security.UnauthorizedException;

import io.helidon.common.buffers.BufferData;
import io.helidon.webclient.websocket.WsClient;
import io.helidon.websocket.WsListener;
import io.helidon.websocket.WsSession;
import org.junit.jupiter.api.Test;

class WebSocketsIntegrationTest {

  @Test
  void supportsRoomsBroadcastSecurityAndTraceContextPropagation() throws Exception {
    WebSocketRooms rooms = WebSocketRooms.create();
    MediaWriter<ChatNotice> codec =
        new MediaWriter<>() {
          @Override
          public String contentType() {
            return "application/json";
          }

          @Override
          public void write(ChatNotice value, OutputStream out) {
            try {
              out.write(
                  ("{\"room\":\"" + value.room() + "\",\"message\":\"" + value.message() + "\"}")
                      .getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
              throw new UncheckedIOException(e);
            }
          }
        };
    List<String> observedPrincipals = new CopyOnWriteArrayList<>();
    List<String> observedTraces = new CopyOnWriteArrayList<>();
    CountDownLatch closedLatch = new CountDownLatch(2);

    WebSocketEndpoint chatEndpoint =
        new WebSocketEndpoint() {
          @Override
          public void onOpen(WebSocketSession session) {
            observedTraces.add(TraceContext.currentTraceId());
            SecurityContext.current().ifPresent(p -> observedPrincipals.add(p.subject()));
            String room = session.pathParam("room").orElse("default");
            assertThat(session.id()).isNotBlank();
            assertThat(session.path()).isEqualTo("/ws/chat/" + room);
            assertThat(session.header("Host")).isPresent();
            assertThat(session.traceId()).isNotBlank();
            rooms.join(room, session);
            session.send(
                new ChatNotice(room, "joined:" + session.queryParam("nick").orElse("anon")), codec);
          }

          @Override
          public void onText(WebSocketSession session, String message) {
            String room = session.pathParam("room").orElse("default");
            rooms.broadcastText(room, message);
          }

          @Override
          public void onBinary(WebSocketSession session, byte[] message) {
            session.sendBinary(message);
          }

          @Override
          public void onClose(WebSocketSession session, WebSocketCloseReason reason) {
            rooms.leaveAll(session);
            closedLatch.countDown();
          }
        };

    WebSockets feature =
        WebSockets.builder()
            .upgradeHandler(
                WebSocketSecurity.authenticate(
                    handshake -> {
                      Optional<String> token = handshake.queryParam("token");
                      if (token.isEmpty()) {
                        return Optional.empty();
                      }
                      if ("bad".equals(token.get())) {
                        throw new UnauthorizedException("Invalid token");
                      }
                      return Optional.of(
                          new Principal("user-" + token.get(), Set.of("CHAT"), Set.of(), Map.of()));
                    }))
            .endpoint("/ws/chat/{room}", chatEndpoint)
            .build();

    Kestrel server = Kestrel.create().port(0).feature(feature).start();
    try {
      WsClient client = WsClient.create();

      // Rejected upgrade when token=bad
      assertThatThrownBy(
              () ->
                  client.connect(
                      URI.create(
                          "ws://localhost:" + server.actualPort() + "/ws/chat/general?token=bad"),
                      new WsListener() {}))
          .isInstanceOf(RuntimeException.class);

      List<String> messages1 = new CopyOnWriteArrayList<>();
      List<byte[]> binaries1 = new CopyOnWriteArrayList<>();
      CountDownLatch joined1 = new CountDownLatch(1);
      CountDownLatch msg1 = new CountDownLatch(1);
      CountDownLatch bin1 = new CountDownLatch(1);
      AtomicReference<WsSession> session1Ref = new AtomicReference<>();

      client.connect(
          URI.create(
              "ws://localhost:" + server.actualPort() + "/ws/chat/general?token=alice&nick=Alice"),
          new WsListener() {
            @Override
            public void onOpen(WsSession session) {
              session1Ref.set(session);
            }

            @Override
            public void onMessage(WsSession session, String text, boolean last) {
              messages1.add(text);
              joined1.countDown();
              if ("hello-room".equals(text)) {
                msg1.countDown();
              }
            }

            @Override
            public void onMessage(WsSession session, BufferData buffer, boolean last) {
              binaries1.add(buffer.readBytes());
              bin1.countDown();
            }
          });
      assertThat(joined1.await(5, TimeUnit.SECONDS)).isTrue();
      assertThat(messages1.getFirst()).contains("\"room\":\"general\"").contains("joined:Alice");

      List<String> messages2 = new CopyOnWriteArrayList<>();
      CountDownLatch joined2 = new CountDownLatch(1);
      CountDownLatch msg2 = new CountDownLatch(1);
      AtomicReference<WsSession> session2Ref = new AtomicReference<>();

      client.connect(
          URI.create("ws://localhost:" + server.actualPort() + "/ws/chat/general?nick=Bob"),
          new WsListener() {
            @Override
            public void onOpen(WsSession session) {
              session2Ref.set(session);
            }

            @Override
            public void onMessage(WsSession session, String text, boolean last) {
              messages2.add(text);
              joined2.countDown();
              if ("hello-room".equals(text)) {
                msg2.countDown();
              }
            }
          });
      assertThat(joined2.await(5, TimeUnit.SECONDS)).isTrue();
      assertThat(rooms.roomSize("general")).isEqualTo(2);

      // Broadcast text from client 1 reaches both client 1 and client 2
      session1Ref.get().send("hello-room", true);
      assertThat(msg1.await(5, TimeUnit.SECONDS)).isTrue();
      assertThat(msg2.await(5, TimeUnit.SECONDS)).isTrue();
      assertThat(messages2).contains("hello-room");

      // Binary echo
      byte[] payload = "bin-data".getBytes(StandardCharsets.UTF_8);
      session1Ref.get().send(BufferData.create(payload), true);
      assertThat(bin1.await(5, TimeUnit.SECONDS)).isTrue();
      assertThat(binaries1.getFirst()).isEqualTo(payload);

      session1Ref.get().close(1000, "bye");
      session2Ref.get().close(1000, "bye");
      assertThat(closedLatch.await(5, TimeUnit.SECONDS)).isTrue();
      assertThat(rooms.roomSize("general")).isZero();
      assertThat(observedPrincipals).containsExactly("user-alice");
      assertThat(observedTraces).hasSize(2).noneMatch(TraceContext.NONE::equals);
    } finally {
      server.stop();
    }
  }

  @Test
  void enforcesMaxFrameBytesIdleTimeoutAndReassemblesFragments() throws Exception {
    List<String> receivedTexts = new CopyOnWriteArrayList<>();
    List<byte[]> receivedBins = new CopyOnWriteArrayList<>();
    AtomicInteger oversizedCloseCode = new AtomicInteger();
    CountDownLatch oversizedClosed = new CountDownLatch(1);
    AtomicInteger idleCloseCode = new AtomicInteger();
    CountDownLatch idleClosed = new CountDownLatch(1);
    CountDownLatch fragDone = new CountDownLatch(2);

    WebSockets feature =
        WebSockets.builder()
            .endpoint(
                "/ws/frag",
                new WebSocketEndpoint() {
                  @Override
                  public void onText(WebSocketSession session, String message) {
                    receivedTexts.add(message);
                    fragDone.countDown();
                  }

                  @Override
                  public void onBinary(WebSocketSession session, byte[] message) {
                    receivedBins.add(message);
                    fragDone.countDown();
                  }
                },
                64,
                Duration.ofSeconds(10))
            .endpoint("/ws/small", new WebSocketEndpoint() {}, 8, Duration.ofSeconds(10))
            .endpoint("/ws/idle", new WebSocketEndpoint() {}, 1024, Duration.ofMillis(80))
            .build();

    Kestrel server = Kestrel.create().port(0).feature(feature).start();
    try {
      WsClient client = WsClient.create();

      // 1. Fragmented text + binary reassembly
      CountDownLatch fragOpen = new CountDownLatch(1);
      AtomicReference<WsSession> fragSession = new AtomicReference<>();
      client.connect(
          URI.create("ws://localhost:" + server.actualPort() + "/ws/frag"),
          new WsListener() {
            @Override
            public void onOpen(WsSession session) {
              fragSession.set(session);
              fragOpen.countDown();
            }
          });
      assertThat(fragOpen.await(5, TimeUnit.SECONDS)).isTrue();
      fragSession.get().send("hel", false);
      fragSession.get().send("lo", true);
      fragSession.get().send(BufferData.create("ab".getBytes(StandardCharsets.UTF_8)), false);
      fragSession.get().send(BufferData.create("cd".getBytes(StandardCharsets.UTF_8)), true);
      assertThat(fragDone.await(5, TimeUnit.SECONDS)).isTrue();
      assertThat(receivedTexts).containsExactly("hello");
      assertThat(receivedBins).containsExactly("abcd".getBytes(StandardCharsets.UTF_8));
      fragSession.get().close(1000, "done");

      // 2. Oversized message closes with 1009 MESSAGE_TOO_BIG
      CountDownLatch smallOpen = new CountDownLatch(1);
      AtomicReference<WsSession> smallSession = new AtomicReference<>();
      client.connect(
          URI.create("ws://localhost:" + server.actualPort() + "/ws/small"),
          new WsListener() {
            @Override
            public void onOpen(WsSession session) {
              smallSession.set(session);
              smallOpen.countDown();
            }

            @Override
            public void onClose(WsSession session, int status, String reason) {
              oversizedCloseCode.set(status);
              oversizedClosed.countDown();
            }
          });
      assertThat(smallOpen.await(5, TimeUnit.SECONDS)).isTrue();
      smallSession.get().send("0123456789", true);
      assertThat(oversizedClosed.await(5, TimeUnit.SECONDS)).isTrue();
      assertThat(oversizedCloseCode.get()).isEqualTo(WebSocketCloseReason.MESSAGE_TOO_BIG);

      // 2b. Oversized multi-frame binary closes with 1009 MESSAGE_TOO_BIG
      CountDownLatch smallBinOpen = new CountDownLatch(1);
      CountDownLatch smallBinClosed = new CountDownLatch(1);
      AtomicInteger smallBinCode = new AtomicInteger();
      AtomicReference<WsSession> smallBinSession = new AtomicReference<>();
      client.connect(
          URI.create("ws://localhost:" + server.actualPort() + "/ws/small"),
          new WsListener() {
            @Override
            public void onOpen(WsSession session) {
              smallBinSession.set(session);
              smallBinOpen.countDown();
            }

            @Override
            public void onClose(WsSession session, int status, String reason) {
              smallBinCode.set(status);
              smallBinClosed.countDown();
            }
          });
      assertThat(smallBinOpen.await(5, TimeUnit.SECONDS)).isTrue();
      smallBinSession.get().send(BufferData.create(new byte[5]), false);
      smallBinSession.get().send(BufferData.create(new byte[5]), true);
      assertThat(smallBinClosed.await(5, TimeUnit.SECONDS)).isTrue();
      assertThat(smallBinCode.get()).isEqualTo(WebSocketCloseReason.MESSAGE_TOO_BIG);

      // 3. Idle timeout closes with 1001 GOING_AWAY
      client.connect(
          URI.create("ws://localhost:" + server.actualPort() + "/ws/idle"),
          new WsListener() {
            @Override
            public void onClose(WsSession session, int status, String reason) {
              idleCloseCode.set(status);
              idleClosed.countDown();
            }
          });
      assertThat(idleClosed.await(5, TimeUnit.SECONDS)).isTrue();
      assertThat(idleCloseCode.get()).isEqualTo(WebSocketCloseReason.GOING_AWAY);
    } finally {
      server.stop();
    }
  }

  public record ChatNotice(String room, String message) {}
}
