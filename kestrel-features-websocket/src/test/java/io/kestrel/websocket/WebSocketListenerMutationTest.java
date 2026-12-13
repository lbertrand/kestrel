package io.kestrel.websocket;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class WebSocketListenerMutationTest {

  @Test
  void fragmentedUtf8CountingOnCloseBoundsAndRoomRemovalOnFailureWork() {
    AtomicReference<String> received = new AtomicReference<>();
    AtomicInteger closedCode = new AtomicInteger();
    WebSocketEndpoint endpoint =
        new WebSocketEndpoint() {
          @Override
          public void onText(WebSocketSession session, String text) {
            received.set(text);
          }

          @Override
          public void onClose(WebSocketSession session, WebSocketCloseReason reason) {
            closedCode.set(reason.code());
          }
        };

    var listener =
        new HelidonWebSocketListener(
            WebSocketPathTemplate.parse("/ws"), endpoint, 10, Duration.ofMinutes(1), hs -> r -> r);
    var wsSession = stubWsSession();

    // 1-byte ('a') + 2-byte ('\u00E9') + 3-byte ('\u20AC') + 4-byte ('\uD83D\uDE00') = 10 bytes
    listener.onMessage(wsSession, "a\u00E9", false);
    listener.onMessage(wsSession, "\u20AC\uD83D\uDE00", true);
    assertThat(received.get()).isEqualTo("a\u00E9\u20AC\uD83D\uDE00");

    // Exceeding 10 bytes across fragments closes with MESSAGE_TOO_BIG
    listener.onMessage(wsSession, "123456", false);
    listener.onMessage(wsSession, "78901", true);

    listener.onClose(wsSession, 999, "bad-code");
    assertThat(closedCode.get()).isEqualTo(WebSocketCloseReason.NORMAL_CLOSURE);

    WebSocketRooms rooms = WebSocketRooms.create();
    var failingOpen = new java.util.concurrent.atomic.AtomicBoolean(true);
    WebSocketSession failing =
        (WebSocketSession)
            java.lang.reflect.Proxy.newProxyInstance(
                WebSocketSession.class.getClassLoader(),
                new Class<?>[] {WebSocketSession.class},
                (p, m, a) ->
                    switch (m.getName()) {
                      case "id" -> "s-fail";
                      case "isOpen" -> failingOpen.get();
                      case "sendText" -> {
                        failingOpen.set(false);
                        throw new IllegalStateException("broken pipe");
                      }
                      case "hashCode" -> System.identityHashCode(p);
                      case "equals" ->
                          a != null
                              && a.length == 1
                              && System.identityHashCode(p) == System.identityHashCode(a[0]);
                      default -> null;
                    });
    rooms.join("room", failing);
    assertThat(rooms.roomSize("room")).isEqualTo(1);
    rooms.broadcastText("room", "hello");
    assertThat(rooms.roomSize("room")).isZero();

    WebSockets ws =
        WebSockets.builder()
            .allowedOrigins(List.of("https://app.example"))
            .maxFrameBytes(1)
            .endpoint("/ws", endpoint)
            .build();
    assertThat(ws.allowedOrigins()).containsExactly("https://app.example");
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> WebSockets.builder().maxFrameBytes(0))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void listenerTracksBinaryFragmentsCloseCodesMarkClosedAndRoomLeaveLock() throws Exception {
    AtomicReference<WebSocketSession> opened = new AtomicReference<>();
    AtomicReference<byte[]> binary = new AtomicReference<>();
    AtomicInteger closedCode = new AtomicInteger();
    AtomicInteger errors = new AtomicInteger();
    WebSocketEndpoint endpoint =
        new WebSocketEndpoint() {
          @Override
          public void onOpen(WebSocketSession session) {
            opened.set(session);
          }

          @Override
          public void onBinary(WebSocketSession session, byte[] payload) {
            binary.set(payload);
          }

          @Override
          public void onClose(WebSocketSession session, WebSocketCloseReason reason) {
            closedCode.set(reason.code());
          }

          @Override
          public void onError(WebSocketSession session, Throwable err) {
            errors.incrementAndGet();
          }
        };

    var listener =
        new HelidonWebSocketListener(
            WebSocketPathTemplate.parse("/ws"), endpoint, 10, Duration.ofMinutes(1), hs -> r -> r);
    var ws1 = stubWsSession();
    listener.onOpen(ws1);
    assertThat(opened.get().isOpen()).isTrue();

    listener.onMessage(ws1, io.helidon.common.buffers.BufferData.create(new byte[6]), false);
    listener.onMessage(ws1, io.helidon.common.buffers.BufferData.create(new byte[5]), true);
    assertThat(binary.get()).isNull();

    listener.onMessage(
        ws1,
        io.helidon.common.buffers.BufferData.create(
            "hi".getBytes(java.nio.charset.StandardCharsets.UTF_8)),
        true);
    assertThat(binary.get()).containsExactly('h', 'i');

    listener.onClose(ws1, 4999, "edge");
    assertThat(closedCode.get()).isEqualTo(4999);
    assertThat(opened.get().isOpen()).isFalse();

    listener.onClose(ws1, 5000, "over");
    assertThat(closedCode.get()).isEqualTo(WebSocketCloseReason.NORMAL_CLOSURE);

    var listener2 =
        new HelidonWebSocketListener(
            WebSocketPathTemplate.parse("/ws"), endpoint, 10, Duration.ofMinutes(1), hs -> r -> r);
    var ws2 = stubWsSession();
    listener2.onOpen(ws2);
    listener2.onError(ws2, new RuntimeException("boom"));
    assertThat(errors.get()).isEqualTo(1);
    assertThat(opened.get().isOpen()).isFalse();

    WebSocketRooms rooms = WebSocketRooms.create();
    rooms.join("r1", opened.get());
    Thread t = Thread.ofVirtual().start(() -> rooms.leave("r1", opened.get()));
    t.join(2_000);
    assertThat(rooms.roomSize("r1")).isZero();
  }

  @Test
  void listenerEnforcesExactUtf8ByteBoundsAndClearsFragmentBuffersOnCloseAndError() {
    AtomicReference<String> received = new AtomicReference<>();
    WebSocketEndpoint endpoint =
        new WebSocketEndpoint() {
          @Override
          public void onText(WebSocketSession session, String text) {
            received.set(text);
          }
        };

    var max4 =
        new HelidonWebSocketListener(
            WebSocketPathTemplate.parse("/ws"), endpoint, 4, Duration.ofMinutes(1), hs -> r -> r);
    var ws4 = stubWsSession();
    max4.onMessage(ws4, "\u007Fabc", true);
    assertThat(received.get()).isEqualTo("\u007Fabc");
    max4.onMessage(ws4, "\u0080abc", true);
    assertThat(received.get()).isEqualTo("\u007Fabc");

    max4.onMessage(ws4, "\u07FFab", true);
    assertThat(received.get()).isEqualTo("\u07FFab");
    max4.onMessage(ws4, "\u0800ab", true);
    assertThat(received.get()).isEqualTo("\u07FFab");

    max4.onMessage(ws4, "\uD83D\uDE00", true);
    assertThat(received.get()).isEqualTo("\uD83D\uDE00");

    var max3 =
        new HelidonWebSocketListener(
            WebSocketPathTemplate.parse("/ws"), endpoint, 3, Duration.ofMinutes(1), hs -> r -> r);
    var ws3 = stubWsSession();
    max3.onMessage(ws3, "\uD83D", true);
    assertThat(received.get()).isEqualTo("\uD83D");
    max3.onMessage(ws3, "\uD83D\uDE00", true);
    assertThat(received.get()).isEqualTo("\uD83D");

    // Partial fragment before onClose/onError is cleared
    max4.onMessage(ws4, "ab", false);
    max4.onClose(ws4, 1000, "done");
    max4.onMessage(ws4, "cd", true);
    assertThat(received.get()).isEqualTo("cd");

    max4.onMessage(ws4, "ef", false);
    max4.onError(ws4, new RuntimeException("err"));
    max4.onMessage(ws4, "gh", true);
    assertThat(received.get()).isEqualTo("gh");
  }

  @Test
  void binaryFragmentsBufferClearingAndSecurityContextWork() {
    AtomicReference<byte[]> receivedBin = new AtomicReference<>();
    AtomicReference<String> openedSubject = new AtomicReference<>();
    WebSocketEndpoint binEndpoint =
        new WebSocketEndpoint() {
          @Override
          public void onOpen(WebSocketSession session) {
            openedSubject.set(
                io.kestrel.security.SecurityContext.current()
                    .map(io.kestrel.security.Principal::subject)
                    .orElse("none"));
          }

          @Override
          public void onBinary(WebSocketSession session, byte[] payload) {
            receivedBin.set(payload);
          }
        };

    var max8 =
        new HelidonWebSocketListener(
            WebSocketPathTemplate.parse("/ws"),
            binEndpoint,
            8,
            Duration.ofMinutes(1),
            hs -> r -> r);
    var ws = stubWsSession();
    max8.onMessage(ws, io.helidon.common.buffers.BufferData.create(new byte[] {1, 2, 3, 4}), false);
    max8.onMessage(ws, io.helidon.common.buffers.BufferData.create(new byte[] {5, 6, 7, 8}), true);
    assertThat(receivedBin.get()).hasSize(8);

    max8.onMessage(ws, io.helidon.common.buffers.BufferData.create(new byte[] {1, 2}), false);
    max8.onClose(ws, 1000, "done");
    max8.onMessage(ws, io.helidon.common.buffers.BufferData.create(new byte[] {9, 10}), true);
    assertThat(receivedBin.get()).containsExactly(9, 10);

    max8.onMessage(ws, io.helidon.common.buffers.BufferData.create(new byte[] {1, 2}), false);
    max8.onError(ws, new RuntimeException("err"));
    max8.onMessage(ws, io.helidon.common.buffers.BufferData.create(new byte[] {11}), true);
    assertThat(receivedBin.get()).containsExactly(11);

    var secured =
        WebSocketSecurity.requireAuthenticated(
            req -> java.util.Optional.of(io.kestrel.security.Principal.builder("alice").build()));
    var sp =
        (WebSocketSession)
            java.lang.reflect.Proxy.newProxyInstance(
                WebSocketSession.class.getClassLoader(),
                new Class<?>[] {WebSocketSession.class},
                (p, m, a) -> "id".equals(m.getName()) ? "s1" : "isOpen".equals(m.getName()));
    secured.onUpgrade(null).apply(() -> binEndpoint.onOpen(sp)).run();
    assertThat(openedSubject.get()).isEqualTo("alice");
  }

  private static io.helidon.websocket.WsSession stubWsSession() {
    return (io.helidon.websocket.WsSession)
        java.lang.reflect.Proxy.newProxyInstance(
            io.helidon.websocket.WsSession.class.getClassLoader(),
            new Class<?>[] {io.helidon.websocket.WsSession.class},
            (proxy, method, args) ->
                switch (method.getName()) {
                  case "prologue" ->
                      io.helidon.http.HttpPrologue.create(
                          "HTTP/1.1", "HTTP", "1.1", io.helidon.http.Method.GET, "/ws", false);
                  case "close" -> proxy;
                  case "toString" -> "stub";
                  case "hashCode" -> 0;
                  case "equals" -> false;
                  default -> null;
                });
  }
}
