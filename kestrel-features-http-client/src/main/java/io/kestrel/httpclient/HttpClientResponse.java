package io.kestrel.httpclient;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import io.kestrel.ProblemDetail;

import org.jspecify.annotations.Nullable;

/**
 * Immutable HTTP response returned by {@link HttpClientRequest#exchange()} and {@link
 * HttpClientRequest#exchange(io.kestrel.media.MediaReader)}.
 *
 * @param <T> The deserialized response body type.
 */
public final class HttpClientResponse<T> {

  private final int status;
  private final Map<String, List<String>> headers;
  private final @Nullable T body;
  private final @Nullable ProblemDetail problemDetail;

  HttpClientResponse(
      int status,
      Map<String, List<String>> rawHeaders,
      @Nullable T body,
      @Nullable ProblemDetail problemDetail) {
    this.status = status;
    TreeMap<String, List<String>> normalized = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    rawHeaders.forEach((key, values) -> normalized.put(key, List.copyOf(values)));
    this.headers = Collections.unmodifiableMap(normalized);
    this.body = body;
    this.problemDetail = problemDetail;
  }

  /** Returns the HTTP status code. */
  public int status() {
    return status;
  }

  /** Returns {@code true} if status is in the {@code 2xx} range. */
  public boolean isSuccessful() {
    return status >= 200 && status < 300;
  }

  /** Returns the first value of a response header (case-insensitive). */
  public Optional<String> header(String name) {
    List<String> values = headers.get(name);
    return values == null || values.isEmpty() ? Optional.empty() : Optional.of(values.getFirst());
  }

  /** Returns all values of a response header (case-insensitive). */
  public List<String> headers(String name) {
    return headers.getOrDefault(name, List.of());
  }

  /** Returns an immutable case-insensitive view of all response headers. */
  public Map<String, List<String>> headers() {
    return headers;
  }

  /** Returns the deserialized body, or {@code null} when absent or non-2xx. */
  public @Nullable T body() {
    return body;
  }

  /** Returns the parsed RFC 9457 {@link ProblemDetail} if the response is a problem payload. */
  public Optional<ProblemDetail> problemDetail() {
    return Optional.ofNullable(problemDetail);
  }
}
