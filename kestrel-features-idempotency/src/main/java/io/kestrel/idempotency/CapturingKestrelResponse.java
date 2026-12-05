package io.kestrel.idempotency;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import io.kestrel.KestrelResponse;
import io.kestrel.MimeTypes;
import io.kestrel.exception.MediaMappingException;
import io.kestrel.http.HttpHeaderNames;
import io.kestrel.media.MediaWriter;

/**
 * Package-private {@link KestrelResponse} decorator capturing status, headers, and body bytes so
 * successful responses can be persisted in {@link IdempotencyStore} and forwarded to the client.
 */
final class CapturingKestrelResponse implements KestrelResponse {

  private int statusCode = 200;
  private final Map<String, String> headers = new LinkedHashMap<>();
  private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();

  @Override
  public int statusCode() {
    return statusCode;
  }

  @Override
  public KestrelResponse status(int code) {
    this.statusCode = code;
    return this;
  }

  @Override
  public KestrelResponse header(String name, String value) {
    headers.put(
        Objects.requireNonNull(name, "name must not be null"),
        Objects.requireNonNull(value, "value must not be null"));
    return this;
  }

  @Override
  public OutputStream outputStream() {
    return buffer;
  }

  @Override
  public void send() {
    // Nothing additional to buffer for an empty response body.
  }

  @Override
  public void send(String body) {
    headers.putIfAbsent(HttpHeaderNames.CONTENT_TYPE, MimeTypes.TEXT_PLAIN);
    byte[] bytes =
        Objects.requireNonNull(body, "body must not be null").getBytes(StandardCharsets.UTF_8);
    buffer.writeBytes(bytes);
  }

  @Override
  public <T> void send(T body, MediaWriter<T> writer) {
    Objects.requireNonNull(writer, "writer must not be null");
    String contentType = writer.contentType();
    if (contentType != null && !contentType.isBlank()) {
      header(HttpHeaderNames.CONTENT_TYPE, contentType);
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

  Map<String, String> capturedHeaders() {
    return Collections.unmodifiableMap(new LinkedHashMap<>(headers));
  }

  byte[] capturedBody() {
    return buffer.toByteArray();
  }

  void flushTo(KestrelResponse target) {
    target.status(statusCode);
    headers.forEach(target::header);
    byte[] body = buffer.toByteArray();
    if (body.length == 0) {
      target.send();
      return;
    }
    try (OutputStream out = target.outputStream()) {
      out.write(body);
    } catch (IOException e) {
      throw new MediaMappingException("Failed to write captured response", e);
    }
  }
}
