package io.kestrel.helidon;

import java.io.IOException;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.Objects;

import io.kestrel.KestrelResponse;
import io.kestrel.ProblemDetail;
import io.kestrel.exception.MediaMappingException;
import io.kestrel.http.HttpHeaderNames;
import io.kestrel.media.MediaWriter;

import io.helidon.webserver.http.ServerResponse;

/** An implementation of KestrelResponse that wraps a Helidon ServerResponse. */
final class HelidonKestrelResponse implements KestrelResponse {

  private final ServerResponse helidonResponse;
  private int statusCode = 200;

  HelidonKestrelResponse(ServerResponse helidonResponse) {
    this.helidonResponse =
        Objects.requireNonNull(helidonResponse, "helidonResponse must not be null");
  }

  @Override
  public int statusCode() {
    return this.statusCode;
  }

  @Override
  public KestrelResponse status(int code) {
    this.statusCode = code;
    this.helidonResponse.status(code);
    return this;
  }

  @Override
  public KestrelResponse header(String name, String value) {
    Objects.requireNonNull(name, "name must not be null");
    Objects.requireNonNull(value, "value must not be null");
    this.helidonResponse.headers().add(HelidonHeaders.resolve(name), value);
    return this;
  }

  @Override
  public OutputStream outputStream() {
    return this.helidonResponse.outputStream();
  }

  @Override
  public void send() {
    this.helidonResponse.send();
  }

  @Override
  public void send(String body) {
    Objects.requireNonNull(body, "body must not be null");
    this.helidonResponse.send(body);
  }

  @Override
  public void send(byte[] body, int offset, int length) {
    Objects.requireNonNull(body, "body must not be null");
    Objects.checkFromIndexSize(offset, length, body.length);
    if (length == 0) {
      this.helidonResponse.send();
      return;
    }
    this.helidonResponse.send(body, offset, length);
  }

  @Override
  public <T> void send(T body, MediaWriter<T> writer) {
    Objects.requireNonNull(writer, "writer must not be null");
    String contentType = writer.contentType();
    if (contentType != null
        && !contentType.isBlank()
        && !this.helidonResponse
            .headers()
            .contains(HelidonHeaders.resolve(HttpHeaderNames.CONTENT_TYPE))) {
      header(HttpHeaderNames.CONTENT_TYPE, contentType);
    }
    SpillingBufferOutputStream out = new SpillingBufferOutputStream(this.helidonResponse);
    try {
      writer.write(body, out);
    } catch (RuntimeException | Error e) {
      out.abortIfSpilled();
      throw e;
    }
    try {
      out.finish();
    } catch (IOException e) {
      throw MediaMappingException.serverWrite("Failed to write response body", e);
    }
  }

  /**
   * Buffers small response bodies up to 64 KiB so Helidon can emit an exact {@code Content-Length}
   * in a single TCP write, spilling transparently to {@link ServerResponse#outputStream()} for
   * larger payloads.
   */
  private static final class SpillingBufferOutputStream extends OutputStream {

    private static final int INITIAL_CAPACITY = 512;
    private static final int MAX_BUFFER_BYTES = 64 * 1024;

    private final ServerResponse helidonResponse;
    private byte @org.jspecify.annotations.Nullable [] buffer = new byte[INITIAL_CAPACITY];
    private int count;
    private @org.jspecify.annotations.Nullable OutputStream spilled;

    SpillingBufferOutputStream(ServerResponse helidonResponse) {
      this.helidonResponse = helidonResponse;
    }

    @Override
    public void write(int b) throws IOException {
      if (spilled != null) {
        spilled.write(b);
        return;
      }
      if (count + 1 > MAX_BUFFER_BYTES) {
        spill();
        Objects.requireNonNull(spilled).write(b);
        return;
      }
      ensureCapacity(count + 1);
      Objects.requireNonNull(buffer)[count++] = (byte) b;
    }

    @Override
    public void write(byte[] b, int off, int len) throws IOException {
      Objects.checkFromIndexSize(off, len, b.length);
      if (len == 0) {
        return;
      }
      if (spilled != null) {
        spilled.write(b, off, len);
        return;
      }
      if (count + len > MAX_BUFFER_BYTES) {
        spill();
        Objects.requireNonNull(spilled).write(b, off, len);
        return;
      }
      ensureCapacity(count + len);
      System.arraycopy(b, off, Objects.requireNonNull(buffer), count, len);
      count += len;
    }

    @Override
    public void flush() throws IOException {
      if (spilled != null) {
        spilled.flush();
      }
    }

    void finish() throws IOException {
      if (spilled != null) {
        spilled.close();
        return;
      }
      if (count == 0) {
        helidonResponse.send();
      } else {
        helidonResponse.send(Objects.requireNonNull(buffer), 0, count);
      }
    }

    void abortIfSpilled() {
      if (spilled != null) {
        try {
          spilled.close();
        } catch (IOException ignored) {
          // Preserve original writer exception
        }
      }
    }

    private void ensureCapacity(int minCapacity) {
      byte[] buf = Objects.requireNonNull(buffer);
      if (minCapacity <= buf.length) {
        return;
      }
      int next = Math.min(MAX_BUFFER_BYTES, Math.max(buf.length << 1, minCapacity));
      buffer = Arrays.copyOf(buf, next);
    }

    private void spill() throws IOException {
      OutputStream out = helidonResponse.outputStream();
      spilled = out;
      if (count > 0 && buffer != null) {
        out.write(buffer, 0, count);
      }
      buffer = null;
      count = 0;
    }
  }

  @Override
  public void problem(ProblemDetail problem) {
    Objects.requireNonNull(problem, "problem must not be null");
    String contentType = ProblemDetail.codec().contentType();
    if (contentType != null && !contentType.isBlank()) {
      this.helidonResponse
          .headers()
          .set(HelidonHeaders.resolve(HttpHeaderNames.CONTENT_TYPE), contentType);
    }
    KestrelResponse.super.problem(problem);
  }
}
