package io.kestrel.helidon;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import io.kestrel.KestrelRequest;
import io.kestrel.exception.MediaMappingException;
import io.kestrel.media.MediaReader;

import io.helidon.webserver.http.ServerRequest;

/** An implementation of KestrelRequest that wraps a Helidon ServerRequest. */
public class HelidonKestrelRequest implements KestrelRequest {

  private final ServerRequest helidonRequest;

  public HelidonKestrelRequest(ServerRequest helidonRequest) {
    this.helidonRequest = helidonRequest;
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
  public InputStream inputStream() {
    return this.helidonRequest.content().inputStream();
  }

  @Override
  public <T> T body(MediaReader<T> reader) {
    Objects.requireNonNull(reader, "reader must not be null");
    try (InputStream in = inputStream()) {
      return reader.read(in);
    } catch (IOException e) {
      throw new MediaMappingException("Failed to read request body", e);
    }
  }

  @Override
  public String body() {
    return this.helidonRequest.content().as(String.class);
  }
}
