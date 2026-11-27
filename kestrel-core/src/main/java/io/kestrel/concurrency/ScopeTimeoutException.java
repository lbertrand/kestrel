package io.kestrel.concurrency;

import java.time.Duration;
import java.util.Objects;

/** Thrown when a {@link TaskScope} exceeds its configured deadline before completing. */
public final class ScopeTimeoutException extends ScopeException {

  private final Duration timeout;

  /**
   * Creates a {@link ScopeTimeoutException} for the given elapsed timeout.
   *
   * @param timeout Configured deadline duration.
   */
  public ScopeTimeoutException(Duration timeout) {
    super(
        "TaskScope timed out after " + Objects.requireNonNull(timeout, "timeout must not be null"));
    this.timeout = timeout;
  }

  /**
   * Returns the configured deadline that expired.
   *
   * @return Timeout duration.
   */
  public Duration timeout() {
    return timeout;
  }
}
