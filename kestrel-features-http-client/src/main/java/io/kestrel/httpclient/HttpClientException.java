package io.kestrel.httpclient;

import java.util.Optional;

import io.kestrel.ProblemDetail;

import org.jspecify.annotations.Nullable;

/**
 * Unchecked exception thrown when an outbound HTTP request fails due to transport errors or a
 * non-2xx HTTP status code.
 */
public class HttpClientException extends RuntimeException {

  private final int status;
  private final @Nullable String responseBody;
  private final @Nullable ProblemDetail problemDetail;

  /** Constructs a transport-level {@link HttpClientException}. */
  public HttpClientException(String message, Throwable cause) {
    super(message, cause);
    this.status = 0;
    this.responseBody = null;
    this.problemDetail = null;
  }

  /** Constructs a client-side resilience {@link HttpClientException} without a cause. */
  protected HttpClientException(String message) {
    super(message);
    this.status = 0;
    this.responseBody = null;
    this.problemDetail = null;
  }

  /** Constructs an HTTP status error {@link HttpClientException}. */
  public HttpClientException(
      int status, @Nullable String responseBody, @Nullable ProblemDetail problemDetail) {
    super(buildMessage(status, problemDetail));
    this.status = status;
    this.responseBody = responseBody;
    this.problemDetail = problemDetail;
  }

  /** Returns the HTTP status code, or {@code 0} for transport/timeout failures. */
  public int status() {
    return status;
  }

  /** Returns {@code true} if the failure occurred before receiving an HTTP response. */
  public boolean isTransportError() {
    return status == 0;
  }

  /** Returns the raw response body when available. */
  public Optional<String> responseBody() {
    return Optional.ofNullable(responseBody);
  }

  /** Returns the parsed RFC 9457 {@link ProblemDetail} when present. */
  public Optional<ProblemDetail> problemDetail() {
    return Optional.ofNullable(problemDetail);
  }

  private static String buildMessage(int status, @Nullable ProblemDetail problemDetail) {
    if (problemDetail != null && problemDetail.title() != null) {
      return "HTTP request failed with status " + status + ": " + problemDetail.title();
    }
    return "HTTP request failed with status " + status;
  }
}
