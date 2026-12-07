package io.kestrel.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import io.kestrel.TraceContext;
import io.kestrel.media.MediaWriter;

import io.helidon.common.buffers.BufferData;
import io.helidon.common.socket.SocketContext;
import io.helidon.http.HttpPrologue;
import io.helidon.http.Method;
import io.helidon.websocket.WsSession;
import org.junit.jupiter.api.Test;

class WebSocketsUnitTest {

  private static final MediaWriter<String> STRING_WRITER =
      new MediaWriter<>() {
        @Override
        public String contentType() {
          return "text/plain";
        }

        @Override
        public void write(String value, OutputStream out) {
          try {
            out.write(("json:" + value).getBytes(StandardCharsets.UTF_8));
          } catch (Exception e) {
            throw new RuntimeException(e);
          }
        }
      };

  @Test
  void validatesCloseReasonHandshakeAndPathTemplate() {
    WebSocketCloseReason normal = WebSocketCloseReason.normal();
    assertThat(normal.code()).isEqualTo(WebSocketCloseReason.NORMAL_CLOSURE);
    assertThat(normal.reason()).isEmpty();
    assertThat(new WebSocketCloseReason(1001, null).reason()).isEmpty();
    assertThat(new WebSocketCloseReason(4999, "max").code()).isEqualTo(4999);
    assertThatThrownBy(() -> new WebSocketCloseReason(999, "bad"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new WebSocketCloseReason(5000, "bad"))
        .isInstanceOf(IllegalArgumentException.class);

    TraceContext tc = TraceContext.create();
    WebSocketHandshake hs =
        WebSocketHandshake.of(
            "/ws/chat/general",
            Map.of("room", "general"),
            Map.of("X-Custom", "val"),
            Map.of("token", "abc"),
            tc);
    assertThat(hs.path()).isEqualTo("/ws/chat/general");
    assertThat(hs.pathParam("room")).contains("general");
    assertThat(hs.pathParams()).containsEntry("room", "general");
    assertThat(hs.header("x-custom")).contains("val");
    assertThat(hs.queryParam("token")).contains("abc");
    assertThat(hs.traceContext()).isEqualTo(tc);

    WebSocketPathTemplate root = WebSocketPathTemplate.parse("/");
    assertThat(root.pattern()).isEqualTo("/");
    assertThat(root.normalizedKey()).isEqualTo("/");
    assertThat(root.extract("/")).isEmpty();

    WebSocketPathTemplate tpl = WebSocketPathTemplate.parse("/ws/rooms/{room}/");
    assertThat(tpl.pattern()).isEqualTo("/ws/rooms/{room}");
    assertThat(tpl.normalizedKey()).isEqualTo("/ws/rooms/{*}");
    assertThat(tpl.extract("/ws/rooms/alpha/")).containsEntry("room", "alpha");
    assertThat(tpl.extract("/ws/rooms")).isEmpty();

    assertThatThrownBy(() -> WebSocketPathTemplate.parse("ws/bad"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> WebSocketPathTemplate.parse("/ws//bad"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> WebSocketPathTemplate.parse("/ws/{123}"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> WebSocketPathTemplate.parse("/ws/{id}/{id}"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> WebSocketPathTemplate.parse("/ws/bad{seg"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void validatesWebSocketsBuilderAndSessionDefaults() {
    WebSocketEndpoint noop = new WebSocketEndpoint() {};
    assertThatThrownBy(() -> WebSockets.builder().build())
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> WebSockets.builder().maxFrameBytes(0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> WebSockets.builder().idleTimeout(Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> WebSockets.builder().endpoint("/a", noop, -1, Duration.ofSeconds(1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> WebSockets.builder().endpoint("/a", noop, 100, Duration.ofSeconds(-1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> WebSockets.builder().endpoint("/ws/{a}", noop).endpoint("/ws/{b}", noop))
        .isInstanceOf(IllegalArgumentException.class);

    WebSockets ws =
        WebSockets.builder()
            .maxFrameBytes(4096)
            .idleTimeout(Duration.ofSeconds(30))
            .upgradeHandler(WebSocketUpgradeHandler.passThrough())
            .endpoint("/ws/echo", noop)
            .build();
    assertThat(ws.maxFrameBytes()).isEqualTo(4096);
    assertThat(ws.idleTimeout()).isEqualTo(Duration.ofSeconds(30));
    assertThat(ws.endpointPaths()).containsExactly("/ws/echo");
    HelidonWebSocketServerFeature feature = (HelidonWebSocketServerFeature) ws.helidonFeature();
    assertThat(feature.name()).isEqualTo("kestrel-websockets");
    assertThat(feature.type()).isEqualTo("kestrel-websockets");

    AtomicReference<String> sent = new AtomicReference<>();
    AtomicInteger closedCode = new AtomicInteger();
    WebSocketSession stub = new StubSession("s1", true, sent, closedCode, false);
    stub.send("hello", STRING_WRITER);
    assertThat(sent.get()).isEqualTo("json:hello");
    stub.close();
    assertThat(closedCode.get()).isEqualTo(WebSocketCloseReason.NORMAL_CLOSURE);
  }

  @Test
  void roomsTrackMembershipBroadcastAndPruneClosedOrFailingSessions() {
    WebSocketRooms rooms = WebSocketRooms.create();
    AtomicReference<String> sentA = new AtomicReference<>();
    AtomicReference<String> sentB = new AtomicReference<>();
    StubSession openA = new StubSession("a", true, sentA, new AtomicInteger(), false);
    StubSession openB = new StubSession("b", true, sentB, new AtomicInteger(), false);
    StubSession closed =
        new StubSession("c", true, new AtomicReference<>(), new AtomicInteger(), false);
    StubSession failing =
        new StubSession("d", true, new AtomicReference<>(), new AtomicInteger(), true);

    rooms.join("lobby", openA);
    rooms.join("lobby", openB);
    rooms.join("lobby", closed);
    rooms.join("lobby", failing);
    closed.close(1000, "done");
    assertThat(rooms.roomSize("lobby")).isEqualTo(4);

    rooms.broadcast("lobby", "ping", STRING_WRITER);
    assertThat(sentA.get()).isEqualTo("json:ping");
    assertThat(sentB.get()).isEqualTo("json:ping");
    // Closed session was pruned during broadcast
    assertThat(rooms.roomSize("lobby")).isEqualTo(3);

    rooms.broadcastText("missing-room", "ignored");
    rooms.leave("missing-room", openA);
    rooms.leave("lobby", openB);
    assertThat(rooms.roomSize("lobby")).isEqualTo(2);

    rooms.leaveAll(openA);
    rooms.leaveAll(failing);
    rooms.leaveAll(openB);
    assertThat(rooms.roomSize("lobby")).isZero();

    WebSocketEndpoint defaults = new WebSocketEndpoint() {};
    defaults.onOpen(openA);
    defaults.onText(openA, "hi");
    defaults.onBinary(openA, new byte[] {1});
    defaults.onClose(openA, WebSocketCloseReason.normal());
    defaults.onError(openA, new RuntimeException("boom"));

    assertThatThrownBy(() -> rooms.join(" ", openA)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void listenerAndSessionHandleTraceContextBoundariesErrorsAndClosedState() {
    TraceContext fromTp =
        HelidonWebSocketListener.resolveTraceContext(
            Map.of("traceparent", "00-0123456789abcdef0123456789abcdef-0123456789abcdef-01"));
    assertThat(fromTp.traceId()).isEqualTo("0123456789abcdef0123456789abcdef");

    TraceContext fromTid =
        HelidonWebSocketListener.resolveTraceContext(
            Map.of("traceparent", "bad", "x-trace-id", "custom-trace-id"));
    assertThat(fromTid.traceId()).isEqualTo("custom-trace-id");

    assertThat(HelidonWebSocketListener.resolveTraceContext(Map.of()).traceId()).isNotBlank();

    List<String> texts = new ArrayList<>();
    List<byte[]> bins = new ArrayList<>();
    List<Throwable> errors = new ArrayList<>();
    List<Integer> closeCodes = new ArrayList<>();

    WebSocketEndpoint endpoint =
        new WebSocketEndpoint() {
          @Override
          public void onText(WebSocketSession session, String message) {
            texts.add(message);
          }

          @Override
          public void onBinary(WebSocketSession session, byte[] message) {
            bins.add(message);
          }

          @Override
          public void onError(WebSocketSession session, Throwable error) {
            errors.add(error);
          }

          @Override
          public void onClose(WebSocketSession session, WebSocketCloseReason reason) {
            closeCodes.add(reason.code());
          }
        };

    HelidonWebSocketListener listener =
        new HelidonWebSocketListener(
            WebSocketPathTemplate.parse("/ws/test"),
            endpoint,
            4,
            Duration.ZERO,
            WebSocketUpgradeHandler.passThrough());

    AtomicInteger wsCloseCalls = new AtomicInteger();
    AtomicInteger lastWsCloseCode = new AtomicInteger();
    WsSession fakeWs =
        new WsSession() {
          @Override
          public WsSession send(String text, boolean last) {
            return this;
          }

          @Override
          public WsSession send(BufferData bufferData, boolean last) {
            return this;
          }

          @Override
          public WsSession ping(BufferData bufferData) {
            return this;
          }

          @Override
          public WsSession pong(BufferData bufferData) {
            return this;
          }

          @Override
          public WsSession close(int code, String reason) {
            wsCloseCalls.incrementAndGet();
            lastWsCloseCode.set(code);
            return this;
          }

          @Override
          public WsSession terminate() {
            return this;
          }

          @Override
          public SocketContext socketContext() {
            throw new UnsupportedOperationException();
          }

          @Override
          public HttpPrologue prologue() {
            return HttpPrologue.create("HTTP/1.1", "HTTP", "1.1", Method.GET, "/ws/test", false);
          }
        };

    listener.onOpen(fakeWs);
    // Exact boundary (4 bytes) succeeds
    listener.onMessage(fakeWs, "1234", true);
    listener.onMessage(fakeWs, BufferData.create(new byte[] {1, 2, 3, 4}), true);
    assertThat(texts).containsExactly("1234");
    assertThat(bins).hasSize(1);

    // Oversized single binary frame closes with 1009
    listener.onMessage(fakeWs, BufferData.create(new byte[] {1, 2, 3, 4, 5}), true);
    assertThat(lastWsCloseCode.get()).isEqualTo(WebSocketCloseReason.MESSAGE_TOO_BIG);

    // Multi-frame text overflow resets buffer and closes
    HelidonWebSocketListener listener2 =
        new HelidonWebSocketListener(
            WebSocketPathTemplate.parse("/ws/test"),
            endpoint,
            4,
            Duration.ZERO,
            WebSocketUpgradeHandler.passThrough());
    listener2.onMessage(fakeWs, "12", false);
    listener2.onMessage(fakeWs, "345", true);
    assertThat(wsCloseCalls.get()).isEqualTo(2);
    // Buffer was reset after overflow; subsequent complete message is processed cleanly
    listener2.onMessage(fakeWs, "ok", true);
    listener2.onMessage(fakeWs, "ab", false);
    listener2.onMessage(fakeWs, "cd", true);
    listener2.onMessage(fakeWs, "ef", false);
    listener2.onMessage(fakeWs, "gh", true);
    assertThat(texts).containsExactly("1234", "ok", "abcd", "efgh");

    // Multi-byte UTF-8 fragments exceeding maxFrameBytes (4) are rejected without O(F^2) copying
    int beforeUtf8Closes = wsCloseCalls.get();
    HelidonWebSocketListener utf8Listener =
        new HelidonWebSocketListener(
            WebSocketPathTemplate.parse("/ws/test"),
            endpoint,
            4,
            Duration.ZERO,
            WebSocketUpgradeHandler.passThrough());
    utf8Listener.onMessage(fakeWs, "é", false); // 2 UTF-8 bytes
    utf8Listener.onMessage(fakeWs, "éé", true); // +4 = 6 > 4 bytes
    assertThat(wsCloseCalls.get()).isEqualTo(beforeUtf8Closes + 1);

    // onError and onClose with out-of-range status normalize to 1000
    RuntimeException boom = new RuntimeException("boom");
    listener2.onError(fakeWs, boom);
    assertThat(errors).containsExactly(boom);
    listener2.onClose(fakeWs, 999, "bad-code");
    assertThat(closeCodes).containsExactly(WebSocketCloseReason.NORMAL_CLOSURE);

    // HelidonWebSocketSession closed-state enforcement, markClosed, and idempotent close
    HelidonWebSocketSession hsSession =
        new HelidonWebSocketSession(
            fakeWs,
            WebSocketHandshake.of("/ws/test", Map.of(), Map.of(), Map.of(), TraceContext.create()));
    assertThat(hsSession.isOpen()).isTrue();
    hsSession.sendBinary(new byte[] {1});
    hsSession.markClosed();
    assertThat(hsSession.isOpen()).isFalse();

    HelidonWebSocketSession hsSession2 =
        new HelidonWebSocketSession(
            fakeWs,
            WebSocketHandshake.of("/ws/test", Map.of(), Map.of(), Map.of(), TraceContext.create()));
    hsSession2.close(1000, "done");
    assertThat(hsSession2.isOpen()).isFalse();
    int closesAfterFirst = wsCloseCalls.get();
    hsSession2.close();
    assertThat(wsCloseCalls.get()).isEqualTo(closesAfterFirst);
    assertThatThrownBy(() -> hsSession2.sendText("x")).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> hsSession2.sendBinary(new byte[] {1}))
        .isInstanceOf(IllegalStateException.class);
  }

  private static final class StubSession implements WebSocketSession {
    private final String id;
    private final AtomicBoolean open;
    private final AtomicReference<String> lastText;
    private final AtomicInteger closedCode;
    private final boolean failOnSend;

    private StubSession(
        String id,
        boolean open,
        AtomicReference<String> lastText,
        AtomicInteger closedCode,
        boolean failOnSend) {
      this.id = id;
      this.open = new AtomicBoolean(open);
      this.lastText = lastText;
      this.closedCode = closedCode;
      this.failOnSend = failOnSend;
    }

    @Override
    public String id() {
      return id;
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
      return "trace";
    }

    @Override
    public boolean isOpen() {
      return open.get();
    }

    @Override
    public void sendText(String text) {
      if (failOnSend) {
        throw new IllegalStateException("broken peer");
      }
      lastText.set(text);
    }

    @Override
    public void sendBinary(byte[] bytes) {}

    @Override
    public void close(int code, String reason) {
      open.set(false);
      closedCode.set(code);
    }
  }
}
