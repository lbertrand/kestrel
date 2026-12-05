package io.kestrel.idempotency;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import io.kestrel.KestrelRequest;
import io.kestrel.TraceContext;
import io.kestrel.media.MediaReader;

/**
 * Package-private {@link KestrelRequest} wrapper serving pre-read body bytes so downstream filters
 * and route handlers can read the request body after SHA-256 fingerprinting.
 */
final class BufferedKestrelRequest implements KestrelRequest {

  private final KestrelRequest delegate;
  private final byte[] bodyBytes;

  BufferedKestrelRequest(KestrelRequest delegate, byte[] bodyBytes) {
    this.delegate = Objects.requireNonNull(delegate, "delegate must not be null");
    this.bodyBytes = Objects.requireNonNull(bodyBytes, "bodyBytes must not be null");
  }

  @Override
  public Optional<String> pathParam(String name) {
    return delegate.pathParam(name);
  }

  @Override
  public <T> Optional<T> pathParam(String name, Class<T> type) {
    return delegate.pathParam(name, type);
  }

  @Override
  public Optional<String> queryParam(String name) {
    return delegate.queryParam(name);
  }

  @Override
  public <T> Optional<T> queryParam(String name, Class<T> type) {
    return delegate.queryParam(name, type);
  }

  @Override
  public List<String> queryParams(String name) {
    return delegate.queryParams(name);
  }

  @Override
  public InputStream inputStream() {
    return new ByteArrayInputStream(bodyBytes);
  }

  @Override
  public <T> T body(MediaReader<T> reader) {
    Objects.requireNonNull(reader, "reader must not be null");
    return reader.read(inputStream());
  }

  @Override
  public String body() {
    return new String(bodyBytes, StandardCharsets.UTF_8);
  }

  @Override
  public Optional<String> header(String name) {
    return delegate.header(name);
  }

  @Override
  public <T> Optional<T> header(String name, Class<T> type) {
    return delegate.header(name, type);
  }

  @Override
  public List<String> headers(String name) {
    return delegate.headers(name);
  }

  @Override
  public Map<String, List<String>> headers() {
    return delegate.headers();
  }

  @Override
  public Optional<String> cookie(String name) {
    return delegate.cookie(name);
  }

  @Override
  public <T> Optional<T> cookie(String name, Class<T> type) {
    return delegate.cookie(name, type);
  }

  @Override
  public Map<String, List<String>> cookies() {
    return delegate.cookies();
  }

  @Override
  public String method() {
    return delegate.method();
  }

  @Override
  public String path() {
    return delegate.path();
  }

  @Override
  public String uri() {
    return delegate.uri();
  }

  @Override
  public Optional<String> remoteAddress() {
    return delegate.remoteAddress();
  }

  @Override
  public String traceId() {
    return delegate.traceId();
  }

  @Override
  public Optional<TraceContext> traceContext() {
    return delegate.traceContext();
  }
}
