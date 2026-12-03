package io.kestrel.ratelimit;

import java.util.Objects;

/**
 * Exception thrown when a request exceeds its configured {@link RateLimiter} quota, mapped to HTTP
 * {@code 429 Too Many Requests} by {@link RateLimiter#exceptionMapper()}.
 */
public final class RateLimitExceededException extends RuntimeException {

  private final RateLimitDecision decision;

  /**
   * Creates a {@link RateLimitExceededException} with the given {@link RateLimitDecision}.
   *
   * @param message Human-readable detail message.
   * @param decision Rate-limit decision containing limit and retry delay.
   */
  public RateLimitExceededException(String message, RateLimitDecision decision) {
    super(Objects.requireNonNull(message, "message must not be null"));
    this.decision = Objects.requireNonNull(decision, "decision must not be null");
  }

  /**
   * Returns the {@link RateLimitDecision} associated with this rejection.
   *
   * @return Rate-limit decision.
   */
  public RateLimitDecision decision() {
    return decision;
  }
}
