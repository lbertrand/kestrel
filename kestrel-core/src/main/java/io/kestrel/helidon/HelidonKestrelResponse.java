package io.kestrel.helidon;

import java.io.IOException;
import java.io.OutputStream;
import java.util.Objects;

import io.kestrel.KestrelResponse;
import io.kestrel.ProblemDetail;
import io.kestrel.exception.MediaMappingException;
import io.kestrel.http.HttpHeaderNames;
import io.kestrel.media.MediaWriter;

import io.helidon.webserver.http.ServerResponse;

/** An implementation of KestrelResponse that wraps a Helidon ServerResponse. */
public class HelidonKestrelResponse implements KestrelResponse {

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
    try (OutputStream out = outputStream()) {
      writer.write(body, out);
    } catch (IOException e) {
      throw MediaMappingException.serverWrite("Failed to write response body", e);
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
