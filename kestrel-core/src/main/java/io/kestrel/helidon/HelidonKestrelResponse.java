package io.kestrel.helidon;

import io.kestrel.KestrelResponse;

import io.helidon.http.Status;
import io.helidon.http.media.MediaContext;
import io.helidon.webserver.http.ServerResponse;

/** An implementation of KestrelResponse that wraps a Helidon ServerResponse. */
public class HelidonKestrelResponse implements KestrelResponse {

  private final ServerResponse helidonResponse;
  private final MediaContext mediaContext; // Add this field

  public HelidonKestrelResponse(ServerResponse helidonResponse, MediaContext mediaContext) {
    this.helidonResponse = helidonResponse;
    this.mediaContext = mediaContext;
  }

  @Override
  public KestrelResponse status(int code) {
    this.helidonResponse.status(code);
    return this;
  }

  @Override
  public KestrelResponse header(String name, String value) {
    this.helidonResponse.header(name, value);
    return this;
  }

  @Override
  public java.io.OutputStream outputStream() {
    return this.helidonResponse.outputStream();
  }

  @Override
  public void send(String body) {
    this.helidonResponse.send(body);
  }

  @Override
  public void send(Object body) {
    this.helidonResponse.send(body);
  }

  @Override
  public void ok() {
    this.helidonResponse.status(Status.OK_200).send();
  }

  @Override
  public void ok(String body) {
    this.helidonResponse.status(Status.OK_200).send(body);
  }

  @Override
  public void ok(Object body) {
    this.status(Status.OK_200.code());
    this.send(body);
  }

  @Override
  public void created(String location) {
    this.helidonResponse.status(Status.CREATED_201).header("Location", location).send();
  }

  @Override
  public void created(Object body) {
    this.status(Status.CREATED_201.code());
    this.send(body);
  }

  @Override
  public void created(Object body, String location) {
    this.helidonResponse.header("Location", location);
    this.created(body);
  }

  @Override
  public void noContent() {
    this.helidonResponse.status(Status.NO_CONTENT_204).send();
  }

  @Override
  public void notFound() {
    this.helidonResponse.status(Status.NOT_FOUND_404).send();
  }

  @Override
  public void notFound(String body) {
    this.helidonResponse.status(Status.NOT_FOUND_404).send(body);
  }

  @Override
  public void notFound(Object body) {
    this.status(Status.NOT_FOUND_404.code());
    this.send(body);
  }

  @Override
  public void badRequest(String body) {
    this.helidonResponse.status(Status.BAD_REQUEST_400).send(body);
  }

  @Override
  public void badRequest(Object body) {
    this.status(Status.BAD_REQUEST_400.code());
    this.send(body);
  }
}
