package io.kestrel.websocket;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

import io.helidon.common.buffers.BufferData;
import io.helidon.websocket.WsSession;

/** Thread-safe {@link WebSocketSession} adapter wrapping Helidon's {@link WsSession}. */
final class HelidonWebSocketSession implements WebSocketSession {

  private final String id = UUID.randomUUID().toString();
  private final WsSession delegate;
  private final WebSocketHandshake handshake;
  private final AtomicBoolean open = new AtomicBoolean(true);
  private final AtomicLong lastActivityNanos = new AtomicLong(System.nanoTime());
  private final ReentrantLock sendLock = new ReentrantLock();

  HelidonWebSocketSession(WsSession delegate, WebSocketHandshake handshake) {
    this.delegate = Objects.requireNonNull(delegate, "delegate must not be null");
    this.handshake = Objects.requireNonNull(handshake, "handshake must not be null");
  }

  @Override
  public String id() {
    return id;
  }

  @Override
  public String path() {
    return handshake.path();
  }

  @Override
  public Optional<String> pathParam(String name) {
    return handshake.pathParam(name);
  }

  @Override
  public Optional<String> header(String name) {
    return handshake.header(name);
  }

  @Override
  public Optional<String> queryParam(String name) {
    return handshake.queryParam(name);
  }

  @Override
  public String traceId() {
    return handshake.traceContext().traceId();
  }

  @Override
  public boolean isOpen() {
    return open.get();
  }

  @Override
  public void sendText(String text) {
    Objects.requireNonNull(text, "text must not be null");
    sendLock.lock();
    try {
      ensureOpen();
      delegate.send(text, true);
      touch();
    } finally {
      sendLock.unlock();
    }
  }

  @Override
  public void sendBinary(byte[] bytes) {
    Objects.requireNonNull(bytes, "bytes must not be null");
    sendLock.lock();
    try {
      ensureOpen();
      delegate.send(BufferData.create(bytes), true);
      touch();
    } finally {
      sendLock.unlock();
    }
  }

  @Override
  public void close(int code, String reason) {
    if (!open.compareAndSet(true, false)) {
      return;
    }
    boolean locked = false;
    try {
      locked = sendLock.tryLock(250, TimeUnit.MILLISECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    try {
      delegate.close(code, reason == null ? "" : reason);
    } finally {
      if (locked) {
        sendLock.unlock();
      }
    }
  }

  void markClosed() {
    open.set(false);
  }

  void touch() {
    lastActivityNanos.set(System.nanoTime());
  }

  long lastActivityNanos() {
    return lastActivityNanos.get();
  }

  private void ensureOpen() {
    if (!open.get()) {
      throw new IllegalStateException("WebSocket session is closed: " + id);
    }
  }
}
