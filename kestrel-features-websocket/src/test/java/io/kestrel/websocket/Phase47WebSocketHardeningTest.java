package io.kestrel.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocketHandshakeException;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import io.kestrel.Kestrel;
import io.kestrel.TraceContext;
import io.kestrel.security.Principal;
import io.kestrel.security.UnauthorizedException;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class Phase47WebSocketHardeningTest {

  @Test
  void rejectsDisallowedOriginAndAllowsConfiguredOrigin() throws Exception {
    Kestrel server =
        Kestrel.create()
            .port(0)
            .feature(
                WebSockets.builder()
                    .allowedOrigins("https://trusted.example")
                    .endpoint("/ws/chat", new WebSocketEndpoint() {})
                    .build())
            .start();

    try (HttpClient client = HttpClient.newHttpClient()) {
      URI uri = URI.create("ws://localhost:" + server.actualPort() + "/ws/chat");

      CompletableFuture<java.net.http.WebSocket> badOrigin =
          client
              .newWebSocketBuilder()
              .header("Origin", "https://evil.example")
              .buildAsync(uri, new java.net.http.WebSocket.Listener() {});
      assertThatThrownBy(badOrigin::join)
          .isInstanceOf(CompletionException.class)
          .hasCauseInstanceOf(WebSocketHandshakeException.class);

      java.net.http.WebSocket okWs =
          client
              .newWebSocketBuilder()
              .header("Origin", "https://trusted.example")
              .buildAsync(uri, new java.net.http.WebSocket.Listener() {})
              .join();
      assertThat(okWs).isNotNull();
      okWs.sendClose(java.net.http.WebSocket.NORMAL_CLOSURE, "done").join();
    } finally {
      server.stop();
    }
  }

  @Test
  void requireAuthenticatedFailsClosedAndRoomsSkipClosedSessions() {
    WebSocketUpgradeHandler handler =
        WebSocketSecurity.requireAuthenticated(hs -> Optional.empty());
    WebSocketHandshake hs =
        WebSocketHandshake.of(
            "/ws",
            java.util.Map.of(),
            java.util.Map.of(),
            java.util.Map.of(),
            TraceContext.create());
    assertThatThrownBy(() -> handler.onUpgrade(hs)).isInstanceOf(UnauthorizedException.class);

    WebSocketUpgradeHandler okHandler =
        WebSocketSecurity.requireAuthenticated(
            h -> Optional.of(Principal.builder("alice").build()));
    assertThat(okHandler.onUpgrade(hs)).isNotNull();

    WebSocketRooms rooms = WebSocketRooms.create();
    WebSocketSession closedSession =
        new WebSocketSession() {
          @Override
          public String id() {
            return "s-closed";
          }

          @Override
          public String path() {
            return "/ws";
          }

          @Override
          public Optional<String> pathParam(String name) {
            return Optional.empty();
          }

          @Override
          public Optional<String> header(String name) {
            return Optional.empty();
          }

          @Override
          public Optional<String> queryParam(String name) {
            return Optional.empty();
          }

          @Override
          public String traceId() {
            return "t1";
          }

          @Override
          public boolean isOpen() {
            return false;
          }

          @Override
          public void sendText(String text) {}

          @Override
          public void sendBinary(byte[] bytes) {}

          @Override
          public void close(int code, String reason) {}
        };
    rooms.join("room1", closedSession);
    assertThat(rooms.roomSize("room1")).isZero();
  }
}
