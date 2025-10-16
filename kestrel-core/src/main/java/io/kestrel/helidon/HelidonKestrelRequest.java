package io.kestrel.helidon;

import java.util.List;
import java.util.Optional;

import io.kestrel.KestrelRequest;

import io.helidon.http.media.MediaContext;
import io.helidon.webserver.http.ServerRequest;

/** An implementation of KestrelRequest that wraps a Helidon ServerRequest. */
public class HelidonKestrelRequest implements KestrelRequest {

  private final ServerRequest helidonRequest;
  private final MediaContext mediaContext; // Add this field

  public HelidonKestrelRequest(ServerRequest helidonRequest, MediaContext mediaContext) {
    this.helidonRequest = helidonRequest;
    this.mediaContext = mediaContext;
  }

  @Override
  public Optional<String> pathParam(String name) {
    return this.helidonRequest.path().pathParameters().first(name).asOptional();
  }

  @Override
  public <T> Optional<T> pathParam(String name, Class<T> type) {
    return this.helidonRequest.path().pathParameters().first(name).as(type).asOptional();
  }

  @Override
  public Optional<String> queryParam(String name) {
    return this.helidonRequest.query().first(name).asOptional();
  }

  @Override
  public <T> Optional<T> queryParam(String name, Class<T> type) {
    return this.helidonRequest.query().first(name).as(type).asOptional();
  }

  @Override
  public List<String> queryParams(String name) {
    return this.helidonRequest.query().all(name);
  }

  @Override
  public java.io.InputStream inputStream() {
    return this.helidonRequest.content().inputStream();
  }

  @Override
  public <T> T body(Class<T> type) {
    return this.helidonRequest.content().as(type);
  }

  // Methods for accessing request properties (e.g., headers, body) will be added here.

  @Override
  public String body() {
    return this.helidonRequest.content().as(String.class);
  }
}
