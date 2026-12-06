package io.kestrel.http;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import io.kestrel.KestrelResponse;
import io.kestrel.MimeTypes;
import io.kestrel.exception.MediaMappingException;
import io.kestrel.media.MediaWriter;

import org.jspecify.annotations.Nullable;

/**
 * Package-private {@link KestrelResponse} decorator capturing status, headers, and body bytes for
 * {@link CompressionFilter} and {@link ConditionalGetFilter}, while passing SSE streams directly
 * through to the underlying {@link KestrelResponse}.
 */
final class CapturingResponseWrapper implements KestrelResponse {

  private record HeaderEntry(String name, String value) {}

  private final KestrelResponse delegate;
  private int statusCode = 200;
  private final List<HeaderEntry> headers = new ArrayList<>();
  private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
  private boolean passThrough;

  CapturingResponseWrapper(KestrelResponse delegate) {
    this.delegate = Objects.requireNonNull(delegate, "delegate must not be null");
  }

  @Override
  public int statusCode() {
    return passThrough ? delegate.statusCode() : statusCode;
  }

  @Override
  public KestrelResponse status(int code) {
    this.statusCode = code;
    if (passThrough) {
      delegate.status(code);
    }
    return this;
  }

  @Override
  public KestrelResponse header(String name, String value) {
    Objects.requireNonNull(name, "name must not be null");
    Objects.requireNonNull(value, "value must not be null");
    if (passThrough) {
      delegate.header(name, value);
      return this;
    }
    headers.add(new HeaderEntry(name, value));
    if (HttpHeaderNames.CONTENT_TYPE.equalsIgnoreCase(name)
        && value.toLowerCase(Locale.ROOT).startsWith(MimeTypes.TEXT_EVENT_STREAM)) {
      enablePassThrough();
    }
    return this;
  }

  @Override
  public OutputStream outputStream() {
    return passThrough ? delegate.outputStream() : buffer;
  }

  @Override
  public void send() {
    if (passThrough) {
      delegate.send();
    }
  }

  @Override
  public void send(String body) {
    Objects.requireNonNull(body, "body must not be null");
    if (passThrough) {
      delegate.send(body);
      return;
    }
    putHeaderIfAbsent(HttpHeaderNames.CONTENT_TYPE, MimeTypes.TEXT_PLAIN);
    buffer.writeBytes(body.getBytes(StandardCharsets.UTF_8));
  }

  @Override
  public <T> void send(T body, MediaWriter<T> writer) {
    Objects.requireNonNull(writer, "writer must not be null");
    if (passThrough) {
      delegate.send(body, writer);
      return;
    }
    String contentType = writer.contentType();
    if (contentType != null && !contentType.isBlank()) {
      header(HttpHeaderNames.CONTENT_TYPE, contentType);
    }
    if (passThrough) {
      try (OutputStream out = delegate.outputStream()) {
        writer.write(body, out);
      } catch (IOException e) {
        throw new MediaMappingException("Failed to write response body", e);
      }
      return;
    }
    writer.write(body, buffer);
  }

  @Override
  public void ok() {
    status(200);
    send();
  }

  @Override
  public void ok(String body) {
    status(200);
    send(body);
  }

  @Override
  public <T> void ok(T body, MediaWriter<T> writer) {
    status(200);
    send(body, writer);
  }

  @Override
  public void created(String location) {
    status(201);
    header(HttpHeaderNames.LOCATION, location);
    send();
  }

  @Override
  public <T> void created(T body, MediaWriter<T> writer) {
    status(201);
    send(body, writer);
  }

  @Override
  public <T> void created(T body, MediaWriter<T> writer, String location) {
    header(HttpHeaderNames.LOCATION, location);
    created(body, writer);
  }

  @Override
  public void noContent() {
    status(204);
    send();
  }

  @Override
  public void notFound() {
    status(404);
    send();
  }

  @Override
  public void notFound(String body) {
    status(404);
    send(body);
  }

  @Override
  public <T> void notFound(T body, MediaWriter<T> writer) {
    status(404);
    send(body, writer);
  }

  @Override
  public void badRequest(String body) {
    status(400);
    send(body);
  }

  @Override
  public <T> void badRequest(T body, MediaWriter<T> writer) {
    status(400);
    send(body, writer);
  }

  boolean isPassThrough() {
    return passThrough;
  }

  @Nullable String headerValue(String name) {
    for (HeaderEntry entry : headers) {
      if (entry.name().equalsIgnoreCase(name)) {
        return entry.value();
      }
    }
    return null;
  }

  boolean hasHeader(String name) {
    return headerValue(name) != null;
  }

  void removeHeader(String name) {
    headers.removeIf(entry -> entry.name().equalsIgnoreCase(name));
  }

  Map<String, String> capturedHeaders() {
    Map<String, String> result = new LinkedHashMap<>();
    for (HeaderEntry entry : headers) {
      result.put(entry.name(), entry.value());
    }
    return Collections.unmodifiableMap(result);
  }

  byte[] capturedBody() {
    return buffer.toByteArray();
  }

  void flushTo(KestrelResponse target) {
    flushBytesTo(target, buffer.toByteArray());
  }

  void flushBytesTo(KestrelResponse target, byte[] body) {
    target.status(statusCode);
    for (HeaderEntry entry : headers) {
      target.header(entry.name(), entry.value());
    }
    if (body.length == 0) {
      target.send();
      return;
    }
    try (OutputStream out = target.outputStream()) {
      out.write(body);
    } catch (IOException e) {
      throw new MediaMappingException("Failed to write response", e);
    }
  }

  private void putHeaderIfAbsent(String name, String value) {
    if (!hasHeader(name)) {
      headers.add(new HeaderEntry(name, value));
    }
  }

  private void enablePassThrough() {
    passThrough = true;
    delegate.status(statusCode);
    for (HeaderEntry entry : headers) {
      delegate.header(entry.name(), entry.value());
    }
  }
}
