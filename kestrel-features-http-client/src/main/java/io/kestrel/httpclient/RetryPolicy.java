package io.kestrel.httpclient;

import java.time.Duration;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.DoubleSupplier;

import io.kestrel.HttpMethod;

import org.jspecify.annotations.Nullable;

/**
 * Immutable, zero-reflection retry policy for outbound HTTP requests supporting exponential
 * backoff, jitter, {@code Retry-After} headers, and safe-method-only defaults.
 */
public final class RetryPolicy {

  private static final Set<Integer> DEFAULT_STATUSES = Set.of(429, 502, 503, 504);
  private static final Set<HttpMethod> DEFAULT_SAFE_METHODS =
      Set.of(HttpMethod.GET, HttpMethod.PUT, HttpMethod.DELETE);
  private static final RetryPolicy NONE = builder().maxAttempts(1).build();

  private final int maxAttempts;
  private final Duration initialBackoff;
  private final Duration maxBackoff;
  private final double multiplier;
  private final double jitterFactor;
  private final Set<Integer> retryOnStatuses;
  private final boolean retryOnNetworkErrors;
  private final boolean retryNonIdempotent;
  private final Set<HttpMethod> retryMethods;

  private RetryPolicy(Builder builder) {
    if (builder.maxBackoff.compareTo(builder.initialBackoff) < 0) {
      throw new IllegalArgumentException(
          "maxBackoff ("
              + builder.maxBackoff
              + ") must be >= initialBackoff ("
              + builder.initialBackoff
              + ")");
    }
    this.maxAttempts = builder.maxAttempts;
    this.initialBackoff = builder.initialBackoff;
    this.maxBackoff = builder.maxBackoff;
    this.multiplier = builder.multiplier;
    this.jitterFactor = builder.jitterFactor;
    this.retryOnStatuses = Set.copyOf(builder.retryOnStatuses);
    this.retryOnNetworkErrors = builder.retryOnNetworkErrors;
    this.retryNonIdempotent = builder.retryNonIdempotent;
    this.retryMethods = Set.copyOf(builder.retryMethods);
  }

  /** Creates a new {@link Builder} with production defaults. */
  public static Builder builder() {
    return new Builder();
  }

  /** Returns a {@link RetryPolicy} with production defaults. */
  public static RetryPolicy defaults() {
    return builder().build();
  }

  /** Returns a {@link RetryPolicy} that disables retries ({@code maxAttempts = 1}). */
  public static RetryPolicy none() {
    return NONE;
  }

  /** Returns maximum total attempts (initial attempt + retries; {@code >= 1}). */
  public int maxAttempts() {
    return maxAttempts;
  }

  /** Returns initial backoff duration before the first retry. */
  public Duration initialBackoff() {
    return initialBackoff;
  }

  /** Returns maximum backoff duration cap. */
  public Duration maxBackoff() {
    return maxBackoff;
  }

  /** Returns exponential backoff multiplier ({@code >= 1.0}). */
  public double multiplier() {
    return multiplier;
  }

  /** Returns jitter factor in {@code [0.0, 1.0]}. */
  public double jitterFactor() {
    return jitterFactor;
  }

  /** Returns HTTP status codes that trigger retries. */
  public Set<Integer> retryOnStatuses() {
    return retryOnStatuses;
  }

  /** Returns whether transport/IO errors trigger retries. */
  public boolean retryOnNetworkErrors() {
    return retryOnNetworkErrors;
  }

  /** Returns whether non-idempotent methods ({@code POST}, {@code PATCH}) are retried. */
  public boolean retryNonIdempotent() {
    return retryNonIdempotent;
  }

  /** Returns the explicit HTTP method set eligible when {@link #retryNonIdempotent()} is false. */
  public Set<HttpMethod> retryMethods() {
    return retryMethods;
  }

  boolean isMethodRetryable(HttpMethod method) {
    return retryNonIdempotent || retryMethods.contains(method);
  }

  boolean shouldRetryStatus(int status) {
    return retryOnStatuses.contains(status);
  }

  Duration computeDelay(
      int attemptNumber, @Nullable Duration retryAfterHeader, DoubleSupplier randomUnit) {
    if (retryAfterHeader != null && !retryAfterHeader.isNegative()) {
      long baseNanos = Math.min(saturateNanos(retryAfterHeader), saturateNanos(maxBackoff));
      double spread = 0.25d * randomUnit.getAsDouble();
      long jittered = Math.min(saturateNanos(maxBackoff), Math.round(baseNanos * (1.0d + spread)));
      return Duration.ofNanos(jittered);
    }
    double exponent = Math.max(0, attemptNumber - 1);
    double rawNanos = initialBackoff.toNanos() * Math.pow(multiplier, exponent);
    long maxNanos = maxBackoff.toNanos();
    long clampedNanos = rawNanos >= maxNanos ? maxNanos : Math.max(0L, Math.round(rawNanos));
    if (jitterFactor > 0.0) {
      double jitterMultiplier = 1.0 + jitterFactor * (2.0 * randomUnit.getAsDouble() - 1.0);
      long jittered = Math.round(clampedNanos * jitterMultiplier);
      clampedNanos = Math.clamp(jittered, 0L, maxNanos);
    }
    return Duration.ofNanos(clampedNanos);
  }

  private static long saturateNanos(Duration d) {
    try {
      return d.toNanos();
    } catch (ArithmeticException overflow) {
      return Long.MAX_VALUE;
    }
  }

  static @Nullable Duration parseRetryAfter(Optional<String> headerValue) {
    if (headerValue.isEmpty()) {
      return null;
    }
    String raw = headerValue.get().trim();
    if (raw.isEmpty()) {
      return null;
    }
    try {
      long seconds = Long.parseLong(raw);
      return seconds < 0 ? null : Duration.ofSeconds(seconds);
    } catch (NumberFormatException ignored) {
      return null;
    }
  }

  /** Fluent builder for {@link RetryPolicy}. */
  public static final class Builder {

    private int maxAttempts = 3;
    private Duration initialBackoff = Duration.ofMillis(100);
    private Duration maxBackoff = Duration.ofSeconds(2);
    private double multiplier = 2.0;
    private double jitterFactor = 0.2;
    private Set<Integer> retryOnStatuses = DEFAULT_STATUSES;
    private boolean retryOnNetworkErrors = true;
    private boolean retryNonIdempotent;
    private Set<HttpMethod> retryMethods = DEFAULT_SAFE_METHODS;

    private Builder() {}

    /** Sets the maximum total attempts ({@code >= 1}). */
    public Builder maxAttempts(int maxAttempts) {
      if (maxAttempts < 1) {
        throw new IllegalArgumentException("maxAttempts must be >= 1: " + maxAttempts);
      }
      this.maxAttempts = maxAttempts;
      return this;
    }

    /** Sets the strictly positive initial backoff duration. */
    public Builder initialBackoff(Duration initialBackoff) {
      this.initialBackoff = validatePositive(initialBackoff, "initialBackoff");
      return this;
    }

    /** Sets the strictly positive maximum backoff duration cap. */
    public Builder maxBackoff(Duration maxBackoff) {
      this.maxBackoff = validatePositive(maxBackoff, "maxBackoff");
      return this;
    }

    /** Sets the exponential backoff multiplier ({@code >= 1.0}). */
    public Builder multiplier(double multiplier) {
      if (!Double.isFinite(multiplier) || multiplier < 1.0) {
        throw new IllegalArgumentException("multiplier must be >= 1.0: " + multiplier);
      }
      this.multiplier = multiplier;
      return this;
    }

    /** Sets the jitter factor in {@code [0.0, 1.0]}. */
    public Builder jitterFactor(double jitterFactor) {
      if (!Double.isFinite(jitterFactor) || jitterFactor < 0.0 || jitterFactor > 1.0) {
        throw new IllegalArgumentException("jitterFactor must be in [0.0, 1.0]: " + jitterFactor);
      }
      this.jitterFactor = jitterFactor;
      return this;
    }

    /** Sets the HTTP status codes that trigger retries. */
    public Builder retryOnStatuses(Set<Integer> statuses) {
      Objects.requireNonNull(statuses, "statuses must not be null");
      for (Integer status : statuses) {
        if (status == null || status < 100 || status > 599) {
          throw new IllegalArgumentException("Invalid HTTP status code: " + status);
        }
      }
      this.retryOnStatuses = Set.copyOf(statuses);
      return this;
    }

    /** Sets whether transport/network errors trigger retries. */
    public Builder retryOnNetworkErrors(boolean retryOnNetworkErrors) {
      this.retryOnNetworkErrors = retryOnNetworkErrors;
      return this;
    }

    /** Sets whether non-idempotent HTTP methods ({@code POST}, {@code PATCH}) may be retried. */
    public Builder retryNonIdempotent(boolean retryNonIdempotent) {
      this.retryNonIdempotent = retryNonIdempotent;
      return this;
    }

    /** Overrides the explicit set of HTTP methods eligible for retry. */
    public Builder retryMethods(Set<HttpMethod> methods) {
      Objects.requireNonNull(methods, "methods must not be null");
      this.retryMethods = methods.isEmpty() ? Set.of() : EnumSet.copyOf(methods);
      return this;
    }

    /** Builds the immutable {@link RetryPolicy}. */
    public RetryPolicy build() {
      return new RetryPolicy(this);
    }

    private static Duration validatePositive(Duration duration, String name) {
      Objects.requireNonNull(duration, name + " must not be null");
      if (duration.isZero() || duration.isNegative()) {
        throw new IllegalArgumentException(name + " must be positive");
      }
      return duration;
    }
  }
}
