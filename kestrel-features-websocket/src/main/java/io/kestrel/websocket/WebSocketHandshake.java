package io.kestrel.websocket;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import io.kestrel.TraceContext;

/**
 * Immutable metadata captured from the HTTP upgrade handshake of a WebSocket connection.
 *
 * <p>Instances are immutable and safe to share across virtual threads.
 */
public final class WebSocketHandshake {

  private final String path;
  private final Map<String, String> pathParams;
  private final Map<String, String> headers;
  private final Map<String, String> queryParams;
  private final TraceContext traceContext;

  private WebSocketHandshake(
      String path,
      Map<String, String> pathParams,
      Map<String, String> headers,
      Map<String, String> queryParams,
      TraceContext traceContext) {
    this.path = path;
    this.pathParams = pathParams;
    this.headers = headers;
    this.queryParams = queryParams;
    this.traceContext = traceContext;
  }

  /**
   * Creates an immutable {@link WebSocketHandshake}.
   *
   * @param path Request path (e.g., {@code "/ws/chat/general"}).
   * @param pathParams Extracted path template parameters.
   * @param headers Request headers (normalized to lowercase keys).
   * @param queryParams Request query parameters.
   * @param traceContext Active {@link TraceContext} for this connection.
   * @return Immutable {@link WebSocketHandshake}.
   */
  public static WebSocketHandshake of(
      String path,
      Map<String, String> pathParams,
      Map<String, String> headers,
      Map<String, String> queryParams,
      TraceContext traceContext) {
    Objects.requireNonNull(path, "path must not be null");
    Objects.requireNonNull(pathParams, "pathParams must not be null");
    Objects.requireNonNull(headers, "headers must not be null");
    Objects.requireNonNull(queryParams, "queryParams must not be null");
    Objects.requireNonNull(traceContext, "traceContext must not be null");

    Map<String, String> normalizedHeaders = new LinkedHashMap<>(headers.size());
    for (Map.Entry<String, String> entry : headers.entrySet()) {
      if (entry.getKey() != null && entry.getValue() != null) {
        normalizedHeaders.put(entry.getKey().toLowerCase(Locale.ROOT), entry.getValue());
      }
    }
    return new WebSocketHandshake(
        path,
        Map.copyOf(pathParams),
        Map.copyOf(normalizedHeaders),
        Map.copyOf(queryParams),
        traceContext);
  }

  /** Returns the matched request path. */
  public String path() {
    return path;
  }

  /** Returns an immutable map of extracted path parameters. */
  public Map<String, String> pathParams() {
    return pathParams;
  }

  /** Returns the extracted path parameter for {@code name}, if present. */
  public Optional<String> pathParam(String name) {
    Objects.requireNonNull(name, "name must not be null");
    return Optional.ofNullable(pathParams.get(name));
  }

  /** Returns the first header value for {@code name} (case-insensitive), if present. */
  public Optional<String> header(String name) {
    Objects.requireNonNull(name, "name must not be null");
    return Optional.ofNullable(headers.get(name.toLowerCase(Locale.ROOT)));
  }

  /** Returns the query parameter value for {@code name}, if present. */
  public Optional<String> queryParam(String name) {
    Objects.requireNonNull(name, "name must not be null");
    return Optional.ofNullable(queryParams.get(name));
  }

  /** Returns the {@link TraceContext} associated with this WebSocket session. */
  public TraceContext traceContext() {
    return traceContext;
  }
}
