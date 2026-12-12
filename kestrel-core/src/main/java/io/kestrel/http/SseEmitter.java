package io.kestrel.http;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

import io.kestrel.media.MediaWriter;

import org.jspecify.annotations.Nullable;

/**
 * Virtual-thread-friendly, lock-free-friendly Server-Sent Events (SSE) stream writer.
 *
 * <p>Events are serialized immediately to UTF-8 {@code text/event-stream} frames and flushed to the
 * underlying response stream; client disconnects transition {@link #isClosed()} cleanly without
 * throwing unchecked exceptions on flush.
 */
public final class SseEmitter implements AutoCloseable {

  private final OutputStream out;
  private final ReentrantLock writeLock = new ReentrantLock();
  private final AtomicBoolean closed = new AtomicBoolean();

  private SseEmitter(OutputStream out) {
    this.out = Objects.requireNonNull(out, "out must not be null");
  }

  /**
   * Creates an {@link SseEmitter} writing to {@code out}.
   *
   * @param out Target response output stream.
   * @return A new {@link SseEmitter}.
   */
  public static SseEmitter of(OutputStream out) {
    return new SseEmitter(out);
  }

  /**
   * Sends an {@link SseEvent} frame and flushes immediately.
   *
   * @param event Event to emit.
   * @throws IllegalStateException if this emitter has already been closed.
   */
  public void send(SseEvent event) {
    Objects.requireNonNull(event, "event must not be null");
    writeAndFlush(event.formatFrame());
  }

  /**
   * Serializes {@code payload} with {@code writer} and emits it as a data-only SSE event.
   *
   * @param payload Payload object.
   * @param writer Zero-reflection {@link MediaWriter}.
   * @param <T> Payload type.
   */
  public <T> void sendJson(T payload, MediaWriter<T> writer) {
    sendJson(null, payload, writer);
  }

  /**
   * Serializes {@code payload} with {@code writer} and emits it as a named SSE event.
   *
   * @param eventName Optional SSE event name.
   * @param payload Payload object.
   * @param writer Zero-reflection {@link MediaWriter}.
   * @param <T> Payload type.
   */
  public <T> void sendJson(@Nullable String eventName, T payload, MediaWriter<T> writer) {
    Objects.requireNonNull(writer, "writer must not be null");
    ExposedByteArrayOutputStream buffer = new ExposedByteArrayOutputStream(128);
    writer.write(payload, buffer);
    String json = buffer.toString(StandardCharsets.UTF_8);
    send(new SseEvent(null, eventName, json, null));
  }

  /**
   * Sends an SSE comment frame (commonly used for keepalive heartbeats).
   *
   * @param text Comment text.
   */
  public void comment(String text) {
    Objects.requireNonNull(text, "text must not be null");
    String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
    StringBuilder sb = new StringBuilder(normalized.length() + 8);
    int start = 0;
    while (true) {
      int nl = normalized.indexOf('\n', start);
      if (nl < 0) {
        sb.append(": ").append(normalized, start, normalized.length()).append('\n');
        break;
      }
      sb.append(": ").append(normalized, start, nl).append('\n');
      start = nl + 1;
    }
    sb.append('\n');
    writeAndFlush(sb.toString());
  }

  /** Returns {@code true} if {@link #close()} was called or the client disconnected. */
  public boolean isClosed() {
    return closed.get();
  }

  @Override
  public void close() {
    if (closed.compareAndSet(false, true)) {
      boolean locked = false;
      try {
        locked = writeLock.tryLock(250, TimeUnit.MILLISECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
      try {
        out.close();
      } catch (IOException ignored) {
        // Client already disconnected
      } finally {
        if (locked) {
          writeLock.unlock();
        }
      }
    }
  }

  private void writeAndFlush(String frame) {
    if (closed.get()) {
      throw new IllegalStateException("SseEmitter is closed");
    }
    byte[] bytes = frame.getBytes(StandardCharsets.UTF_8);
    writeLock.lock();
    try {
      if (closed.get()) {
        throw new IllegalStateException("SseEmitter is closed");
      }
      out.write(bytes);
      out.flush();
    } catch (IOException e) {
      closed.set(true);
      try {
        out.close();
      } catch (IOException ignored) {
        // Client already disconnected
      }
    } finally {
      writeLock.unlock();
    }
  }
}
