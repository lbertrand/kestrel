package io.kestrel.helidon;

import java.io.IOException;
import java.io.OutputStream;
import java.util.Objects;

import io.kestrel.KestrelResponse;
import io.kestrel.exception.MediaMappingException;
import io.kestrel.http.HttpHeaderNames;
import io.kestrel.media.MediaWriter;

import io.helidon.http.Status;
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
    this.helidonResponse.header(name, value);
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

  @Override
  public void ok() {
    this.statusCode = Status.OK_200.code();
    this.helidonResponse.status(Status.OK_200).send();
  }

  @Override
  public void ok(String body) {
    this.statusCode = Status.OK_200.code();
    this.helidonResponse.status(Status.OK_200).send(body);
  }

  @Override
  public <T> void ok(T body, MediaWriter<T> writer) {
    status(Status.OK_200.code());
    send(body, writer);
  }

  @Override
  public void created(String location) {
    this.statusCode = Status.CREATED_201.code();
    this.helidonResponse
        .status(Status.CREATED_201)
        .header(HttpHeaderNames.LOCATION, location)
        .send();
  }

  @Override
  public <T> void created(T body, MediaWriter<T> writer) {
    status(Status.CREATED_201.code());
    send(body, writer);
  }

  @Override
  public <T> void created(T body, MediaWriter<T> writer, String location) {
    header(HttpHeaderNames.LOCATION, location);
    created(body, writer);
  }

  @Override
  public void noContent() {
    this.statusCode = Status.NO_CONTENT_204.code();
    this.helidonResponse.status(Status.NO_CONTENT_204).send();
  }

  @Override
  public void notFound() {
    this.statusCode = Status.NOT_FOUND_404.code();
    this.helidonResponse.status(Status.NOT_FOUND_404).send();
  }

  @Override
  public void notFound(String body) {
    this.statusCode = Status.NOT_FOUND_404.code();
    this.helidonResponse.status(Status.NOT_FOUND_404).send(body);
  }

  @Override
  public <T> void notFound(T body, MediaWriter<T> writer) {
    status(Status.NOT_FOUND_404.code());
    send(body, writer);
  }

  @Override
  public void badRequest(String body) {
    this.statusCode = Status.BAD_REQUEST_400.code();
    this.helidonResponse.status(Status.BAD_REQUEST_400).send(body);
  }

  @Override
  public <T> void badRequest(T body, MediaWriter<T> writer) {
    status(Status.BAD_REQUEST_400.code());
    send(body, writer);
  }
}
