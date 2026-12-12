package io.kestrel.websocket;

import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;

import io.kestrel.TraceContext;

import io.helidon.common.buffers.BufferData;
import io.helidon.common.uri.UriQuery;
import io.helidon.http.Header;
import io.helidon.http.Headers;
import io.helidon.http.HttpPrologue;
import io.helidon.websocket.WsListener;
import io.helidon.websocket.WsSession;
import io.helidon.websocket.WsUpgradeException;
import org.jspecify.annotations.Nullable;

/**
 * Per-connection Helidon {@link WsListener} bridging lifecycle callbacks to {@link
 * WebSocketEndpoint} with {@link TraceContext} propagation, frame size enforcement, fragment
 * reassembly, and virtual-thread idle timeout watching.
 */
final class HelidonWebSocketListener implements WsListener {

  private final WebSocketPathTemplate template;
  private final WebSocketEndpoint endpoint;
  private final int maxFrameBytes;
  private final Duration idleTimeout;
  private final WebSocketUpgradeHandler upgradeHandler;
  private final Set<String> allowedOrigins;

  private record TextAccumulator(StringBuilder buffer, int utf8Bytes) {}

  private volatile @Nullable WebSocketHandshake handshake;
  private volatile UnaryOperator<Runnable> scopeWrapper = UnaryOperator.identity();
  private final AtomicReference<@Nullable HelidonWebSocketSession> session =
      new AtomicReference<>();
  private final AtomicReference<@Nullable Thread> idleWatcher = new AtomicReference<>();

  private final AtomicReference<@Nullable TextAccumulator> textBuffer = new AtomicReference<>();
  private final AtomicReference<@Nullable ByteArrayOutputStream> binaryBuffer =
      new AtomicReference<>();

  HelidonWebSocketListener(
      WebSocketPathTemplate template,
      WebSocketEndpoint endpoint,
      int maxFrameBytes,
      Duration idleTimeout,
      WebSocketUpgradeHandler upgradeHandler) {
    this(template, endpoint, maxFrameBytes, idleTimeout, upgradeHandler, Set.of());
  }

  HelidonWebSocketListener(
      WebSocketPathTemplate template,
      WebSocketEndpoint endpoint,
      int maxFrameBytes,
      Duration idleTimeout,
      WebSocketUpgradeHandler upgradeHandler,
      Set<String> allowedOrigins) {
    this.template = template;
    this.endpoint = endpoint;
    this.maxFrameBytes = maxFrameBytes;
    this.idleTimeout = idleTimeout;
    this.upgradeHandler = upgradeHandler;
    this.allowedOrigins = allowedOrigins;
  }

  @Override
  public Optional<Headers> onHttpUpgrade(HttpPrologue prologue, Headers headers)
      throws WsUpgradeException {
    String path = prologue.uriPath().path();
    Map<String, String> pathParams = template.extract(path);
    Map<String, String> headerMap = extractHeaders(headers);
    if (!allowedOrigins.isEmpty()) {
      String origin = headerMap.get("origin");
      if (origin == null || !allowedOrigins.contains(origin)) {
        throw new WsUpgradeException("WebSocket Origin not allowed");
      }
    }
    Map<String, String> queryMap = extractQuery(prologue.query());
    TraceContext traceContext = resolveTraceContext(headerMap);
    WebSocketHandshake captured =
        WebSocketHandshake.of(path, pathParams, headerMap, queryMap, traceContext);
    this.handshake = captured;
    try {
      this.scopeWrapper = upgradeHandler.onUpgrade(captured);
    } catch (RuntimeException ex) {
      throw new WsUpgradeException("WebSocket upgrade rejected: " + ex.getMessage(), ex);
    }
    return Optional.empty();
  }

  @Override
  public void onOpen(WsSession wsSession) {
    HelidonWebSocketSession active = resolveSession(wsSession);
    startIdleWatcher(active);
    runScoped(active, () -> endpoint.onOpen(active));
  }

  @Override
  public void onMessage(WsSession wsSession, String text, boolean last) {
    HelidonWebSocketSession active = resolveSession(wsSession);
    active.touch();
    String complete = appendTextFragment(active, text, last);
    if (complete != null) {
      runScoped(active, () -> endpoint.onText(active, complete));
    }
  }

  @Override
  public void onMessage(WsSession wsSession, BufferData buffer, boolean last) {
    HelidonWebSocketSession active = resolveSession(wsSession);
    active.touch();
    ByteArrayOutputStream existing = binaryBuffer.get();
    long currentSize = existing != null ? existing.size() : 0L;
    if (currentSize + buffer.available() > maxFrameBytes) {
      binaryBuffer.set(null);
      active.close(WebSocketCloseReason.MESSAGE_TOO_BIG, "Message exceeds maxFrameBytes");
      return;
    }
    byte[] complete = appendBinaryFragment(active, buffer.readBytes(), last);
    if (complete != null) {
      runScoped(active, () -> endpoint.onBinary(active, complete));
    }
  }

  @Override
  public void onClose(WsSession wsSession, int status, String reason) {
    HelidonWebSocketSession active = resolveSession(wsSession);
    active.markClosed();
    stopIdleWatcher();
    textBuffer.set(null);
    binaryBuffer.set(null);
    int validCode =
        (status >= WebSocketCloseReason.NORMAL_CLOSURE && status <= 4999)
            ? status
            : WebSocketCloseReason.NORMAL_CLOSURE;
    WebSocketCloseReason closeReason = new WebSocketCloseReason(validCode, reason);
    runScoped(active, () -> endpoint.onClose(active, closeReason));
  }

  @Override
  public void onError(WsSession wsSession, Throwable t) {
    stopIdleWatcher();
    textBuffer.set(null);
    binaryBuffer.set(null);
    HelidonWebSocketSession active = resolveSession(wsSession);
    try {
      runScoped(active, () -> endpoint.onError(active, t));
    } finally {
      active.markClosed();
    }
  }

  private @Nullable String appendTextFragment(
      HelidonWebSocketSession active, String text, boolean last) {
    TextAccumulator acc = textBuffer.get();
    int incomingBytes = utf8ByteLength(text);
    if (acc == null) {
      if (incomingBytes > maxFrameBytes) {
        active.close(WebSocketCloseReason.MESSAGE_TOO_BIG, "Message exceeds maxFrameBytes");
        return null;
      }
      if (last) {
        return text;
      }
      textBuffer.set(new TextAccumulator(new StringBuilder(text), incomingBytes));
      return null;
    }
    long totalBytes = (long) acc.utf8Bytes() + incomingBytes;
    if (totalBytes > maxFrameBytes) {
      textBuffer.set(null);
      active.close(WebSocketCloseReason.MESSAGE_TOO_BIG, "Message exceeds maxFrameBytes");
      return null;
    }
    acc.buffer().append(text);
    if (last) {
      textBuffer.set(null);
      return acc.buffer().toString();
    }
    textBuffer.set(new TextAccumulator(acc.buffer(), (int) totalBytes));
    return null;
  }

  private static int utf8ByteLength(CharSequence s) {
    int count = 0;
    for (int i = 0, len = s.length(); i < len; i++) {
      char ch = s.charAt(i);
      if (ch < 0x80) {
        count++;
      } else if (ch < 0x800) {
        count += 2;
      } else if (Character.isHighSurrogate(ch)
          && i + 1 < len
          && Character.isLowSurrogate(s.charAt(i + 1))) {
        count += 4;
        i++;
      } else {
        count += 3;
      }
    }
    return count;
  }

  private byte @Nullable [] appendBinaryFragment(
      HelidonWebSocketSession active, byte[] chunk, boolean last) {
    ByteArrayOutputStream buf = binaryBuffer.get();
    if (buf == null) {
      if (chunk.length > maxFrameBytes) {
        active.close(WebSocketCloseReason.MESSAGE_TOO_BIG, "Message exceeds maxFrameBytes");
        return null;
      }
      if (last) {
        return chunk;
      }
      ByteArrayOutputStream created = new ByteArrayOutputStream(chunk.length);
      created.writeBytes(chunk);
      binaryBuffer.set(created);
      return null;
    }
    if (buf.size() + chunk.length > maxFrameBytes) {
      binaryBuffer.set(null);
      active.close(WebSocketCloseReason.MESSAGE_TOO_BIG, "Message exceeds maxFrameBytes");
      return null;
    }
    buf.writeBytes(chunk);
    if (last) {
      binaryBuffer.set(null);
      return buf.toByteArray();
    }
    return null;
  }

  private void runScoped(HelidonWebSocketSession active, Runnable action) {
    WebSocketHandshake activeHandshake =
        handshake != null ? handshake : fallbackHandshake(active.path());
    activeHandshake.traceContext().run(() -> scopeWrapper.apply(action).run());
  }

  private HelidonWebSocketSession resolveSession(WsSession wsSession) {
    HelidonWebSocketSession existing = this.session.get();
    if (existing != null) {
      return existing;
    }
    WebSocketHandshake activeHandshake =
        this.handshake != null
            ? this.handshake
            : fallbackHandshake(wsSession.prologue().uriPath().path());
    HelidonWebSocketSession created = new HelidonWebSocketSession(wsSession, activeHandshake);
    if (this.session.compareAndSet(null, created)) {
      return created;
    }
    return Objects.requireNonNull(this.session.get());
  }

  private WebSocketHandshake fallbackHandshake(String path) {
    return WebSocketHandshake.of(path, Map.of(), Map.of(), Map.of(), TraceContext.create());
  }

  private void startIdleWatcher(HelidonWebSocketSession active) {
    long timeoutNanos = idleTimeout.toNanos();
    if (timeoutNanos <= 0L) {
      return;
    }
    Thread watcher =
        Thread.ofVirtual()
            .name("kestrel-ws-idle-" + active.id())
            .start(
                () -> {
                  while (active.isOpen()) {
                    long elapsed = System.nanoTime() - active.lastActivityNanos();
                    long remainingNanos = timeoutNanos - elapsed;
                    if (remainingNanos <= 0L) {
                      active.close(WebSocketCloseReason.GOING_AWAY, "Idle timeout");
                      return;
                    }
                    long sleepMillis = Math.max(1L, remainingNanos / 1_000_000L);
                    try {
                      Thread.sleep(sleepMillis);
                    } catch (InterruptedException ignored) {
                      return;
                    }
                  }
                });
    Thread previous = this.idleWatcher.getAndSet(watcher);
    if (previous != null) {
      previous.interrupt();
    }
    if (!active.isOpen()) {
      stopIdleWatcher();
    }
  }

  private void stopIdleWatcher() {
    Thread watcher = this.idleWatcher.getAndSet(null);
    if (watcher != null && watcher != Thread.currentThread()) {
      watcher.interrupt();
    }
  }

  private static Map<String, String> extractHeaders(Headers headers) {
    Map<String, String> map = new LinkedHashMap<>();
    for (Header header : headers) {
      map.putIfAbsent(header.name().toLowerCase(Locale.ROOT), header.get());
    }
    return map;
  }

  private static Map<String, String> extractQuery(UriQuery query) {
    Map<String, String> map = new LinkedHashMap<>();
    for (String name : query.names()) {
      query.first(name).ifPresent(value -> map.put(name, value));
    }
    return map;
  }

  static TraceContext resolveTraceContext(Map<String, String> headers) {
    return TraceContext.fromHeaders(
        name -> {
          String exact = headers.get(name);
          return exact != null ? exact : headers.get(name.toLowerCase(Locale.ROOT));
        });
  }
}
