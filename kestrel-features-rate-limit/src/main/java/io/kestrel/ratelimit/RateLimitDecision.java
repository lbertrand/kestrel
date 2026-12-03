package io.kestrel.ratelimit;

import java.time.Duration;
import java.util.Objects;

/**
 * Immutable outcome of a {@link RateLimiter#tryAcquire(String)} token acquisition attempt.
 *
 * @param allowed {@code true} if a permit was acquired.
 * @param remaining Remaining permits available in the bucket after this attempt.
 * @param limit Maximum burst permit capacity.
 * @param retryAfter Suggested wait duration before retrying when {@code allowed} is {@code false}.
 */
public record RateLimitDecision(boolean allowed, int remaining, int limit, Duration retryAfter) {

  public RateLimitDecision {
    if (remaining < 0) {
      throw new IllegalArgumentException("remaining must be >= 0");
    }
    if (limit < 1) {
      throw new IllegalArgumentException("limit must be >= 1");
    }
    Objects.requireNonNull(retryAfter, "retryAfter must not be null");
    if (retryAfter.isNegative()) {
      throw new IllegalArgumentException("retryAfter must not be negative");
    }
  }

  /**
   * Creates an allowed {@link RateLimitDecision}.
   *
   * @param remaining Remaining permits after acquisition.
   * @param limit Maximum burst limit.
   * @return Allowed decision with {@link Duration#ZERO} retry delay.
   */
  public static RateLimitDecision allowed(int remaining, int limit) {
    return new RateLimitDecision(true, remaining, limit, Duration.ZERO);
  }

  /**
   * Creates a rejected {@link RateLimitDecision}.
   *
   * @param limit Maximum burst limit.
   * @param retryAfter Delay until the next permit becomes available.
   * @return Rejected decision with {@code 0} remaining permits.
   */
  public static RateLimitDecision rejected(int limit, Duration retryAfter) {
    return new RateLimitDecision(false, 0, limit, retryAfter);
  }
}
