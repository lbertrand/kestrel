package io.kestrel.httpclient;

import java.time.Duration;
import java.util.Objects;

/**
 * Exception thrown immediately when an outbound HTTP request is short-circuited by an open {@link
 * CircuitBreaker}.
 */
public class CircuitOpenException extends HttpClientException {

  private final String breakerName;
  private final Duration remainingOpenDuration;

  /**
   * Creates a new {@link CircuitOpenException}.
   *
   * @param breakerName Name of the open circuit breaker.
   * @param remainingOpenDuration Remaining duration before transitioning to {@code HALF_OPEN}.
   */
  public CircuitOpenException(String breakerName, Duration remainingOpenDuration) {
    super(
        "Circuit breaker '"
            + Objects.requireNonNull(breakerName, "breakerName must not be null")
            + "' is OPEN (remaining="
            + Objects.requireNonNull(
                remainingOpenDuration, "remainingOpenDuration must not be null")
            + ")");
    this.breakerName = breakerName;
    this.remainingOpenDuration = remainingOpenDuration;
  }

  /** Returns the name of the circuit breaker that rejected the call. */
  public String breakerName() {
    return breakerName;
  }

  /** Returns the remaining duration until the breaker may transition to {@code HALF_OPEN}. */
  public Duration remainingOpenDuration() {
    return remainingOpenDuration;
  }
}
