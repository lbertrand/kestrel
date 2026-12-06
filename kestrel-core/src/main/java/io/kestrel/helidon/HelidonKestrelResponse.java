package io.kestrel.helidon;

import java.io.IOException;
import java.io.OutputStream;
import java.util.Objects;

import io.kestrel.KestrelResponse;
import io.kestrel.exception.MediaMappingException;
import io.kestrel.http.HttpHeaderNames;
import io.kestrel.media.MediaWriter;

import io.helidon.webserver.http.ServerResponse;

/** An implementation of KestrelResponse that wraps a Helidon ServerResponse. */
public class HelidonKestrelResponse implements KestrelResponse {

  private final ServerResponse helidonResponse;
  private int statusCode = 200;

  public HelidonKestrelResponse(ServerResponse helidonResponse) {
    this.helidonResponse = helidonResponse;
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
    this.helidonResponse.header(HelidonHeaders.resolve(name), value);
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
    this.helidonResponse.send(body);
  }

  @Override
  public <T> void send(T body, MediaWriter<T> writer) {
    Objects.requireNonNull(writer, "writer must not be null");
    String contentType = writer.contentType();
    if (contentType != null && !contentType.isBlank()) {
      header(HttpHeaderNames.CONTENT_TYPE, contentType);
    }
    try (OutputStream out = outputStream()) {
      writer.write(body, out);
    } catch (IOException e) {
      throw new MediaMappingException("Failed to write response body", e);
    }
  }
}
