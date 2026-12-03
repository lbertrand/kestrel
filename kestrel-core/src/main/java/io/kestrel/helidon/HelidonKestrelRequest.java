package io.kestrel.helidon;

import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import io.kestrel.KestrelRequest;
import io.kestrel.exception.MediaMappingException;
import io.kestrel.http.HttpHeaderNames;
import io.kestrel.media.MediaReader;

import io.helidon.http.HeaderName;
import io.helidon.http.HeaderNames;
import io.helidon.webserver.http.ServerRequest;

/** An implementation of KestrelRequest that wraps a Helidon ServerRequest. */
public class HelidonKestrelRequest implements KestrelRequest {

  private static final Map<String, HeaderName> COMMON_HEADERS =
      Map.ofEntries(
          Map.entry(HttpHeaderNames.AUTHORIZATION, HeaderNames.AUTHORIZATION),
          Map.entry(HttpHeaderNames.CONTENT_TYPE, HeaderNames.CONTENT_TYPE),
          Map.entry(HttpHeaderNames.ACCEPT, HeaderNames.ACCEPT),
          Map.entry(HttpHeaderNames.ORIGIN, HeaderNames.ORIGIN),
          Map.entry(HttpHeaderNames.COOKIE, HeaderNames.COOKIE),
          Map.entry(HttpHeaderNames.USER_AGENT, HeaderNames.USER_AGENT),
          Map.entry(HttpHeaderNames.HOST, HeaderNames.HOST),
          Map.entry(HttpHeaderNames.LOCATION, HeaderNames.LOCATION),
          Map.entry(HttpHeaderNames.CACHE_CONTROL, HeaderNames.CACHE_CONTROL),
          Map.entry(HttpHeaderNames.TRACEPARENT, HeaderNames.create(HttpHeaderNames.TRACEPARENT)),
          Map.entry(HttpHeaderNames.X_TRACE_ID, HeaderNames.create(HttpHeaderNames.X_TRACE_ID)));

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

  @Override
  public Optional<String> header(String name) {
    Objects.requireNonNull(name, "name must not be null");
    return this.helidonRequest.headers().first(toHeaderName(name));
  }

  @Override
  public <T> Optional<T> header(String name, Class<T> type) {
    Objects.requireNonNull(type, "type must not be null");
    return header(name).flatMap(value -> RequestValueConverter.convert(value, type));
  }

  @Override
  public List<String> headers(String name) {
    Objects.requireNonNull(name, "name must not be null");
    return List.copyOf(this.helidonRequest.headers().all(toHeaderName(name), List::of));
  }

  @Override
  public Map<String, List<String>> headers() {
    return copyMultiMap(this.helidonRequest.headers().toMap());
  }

  @Override
  public Optional<String> cookie(String name) {
    Objects.requireNonNull(name, "name must not be null");
    return this.helidonRequest.headers().cookies().first(name).asOptional();
  }

  @Override
  public <T> Optional<T> cookie(String name, Class<T> type) {
    Objects.requireNonNull(type, "type must not be null");
    return cookie(name).flatMap(value -> RequestValueConverter.convert(value, type));
  }

  @Override
  public Map<String, List<String>> cookies() {
    return copyMultiMap(this.helidonRequest.headers().cookies().toMap());
  }

  @Override
  public String method() {
    return this.helidonRequest.prologue().method().text();
  }

  @Override
  public String path() {
    return this.helidonRequest.path().path();
  }

  @Override
  public String uri() {
    return this.helidonRequest.requestedUri().toUri().toString();
  }

  @Override
  public Optional<String> remoteAddress() {
    return Optional.ofNullable(this.helidonRequest.remotePeer().host()).filter(h -> !h.isBlank());
  }

  private static Map<String, List<String>> copyMultiMap(Map<String, List<String>> source) {
    if (source.isEmpty()) {
      return Map.of();
    }
    Map<String, List<String>> copy = new LinkedHashMap<>(source.size());
    source.forEach((key, values) -> copy.put(key, List.copyOf(values)));
    return Collections.unmodifiableMap(copy);
  }

  private static HeaderName toHeaderName(String name) {
    HeaderName cached = COMMON_HEADERS.get(name);
    return cached != null ? cached : HeaderNames.create(name);
  }
}
