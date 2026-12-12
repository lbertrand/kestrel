package io.kestrel.ratelimit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;

import io.kestrel.ExceptionMapper;
import io.kestrel.KestrelFilter;
import io.kestrel.KestrelRequest;
import io.kestrel.KestrelResponse;
import io.kestrel.ProblemDetail;
import io.kestrel.http.HttpHeaderNames;

/**
 * Lock-free token-bucket rate limiter with bounded key tracking, {@link Clock} injection, and RFC
 * 9457 {@code 429 Too Many Requests} enforcement.
 */
public final class RateLimiter {

  /** Response header reporting the bucket's maximum permit limit. */
  public static final String HEADER_LIMIT = "X-RateLimit-Limit";

  /** Response header reporting remaining permits in the current window. */
  public static final String HEADER_REMAINING = "X-RateLimit-Remaining";

  private static final int MAX_KEY_LENGTH = 128;

  private final int permits;
  private final int burst;
  private final Duration period;
  private final long periodMillis;
  private final long staleThresholdMillis;
  private final double tokensPerMilli;
  private final int maxTrackedKeys;
  private final Function<KestrelRequest, String> keyExtractor;
  private final Clock clock;
  private final ConcurrentHashMap<String, TokenBucket> buckets = new ConcurrentHashMap<>();
  private final ReentrantLock evictionLock = new ReentrantLock();
  private final AtomicLong lastEvictionMillis = new AtomicLong();
  private final long evictionCooldownMillis;
  private final String burstHeaderValue;
  private final TokenBucket overflowBucket;

  private RateLimiter(Builder builder) {
    this.permits = builder.permits;
    this.burst = builder.burst > 0 ? builder.burst : builder.permits;
    this.period = Objects.requireNonNull(builder.period, "period must not be null");
    this.periodMillis = this.period.toMillis();
    this.tokensPerMilli = (double) this.permits / (double) this.periodMillis;
    this.staleThresholdMillis =
        Math.max(this.periodMillis, (long) Math.ceil((double) this.burst / this.tokensPerMilli));
    this.maxTrackedKeys = builder.maxTrackedKeys;
    this.evictionCooldownMillis = Math.min(1_000L, Math.max(100L, this.staleThresholdMillis / 4L));
    this.burstHeaderValue = String.valueOf(this.burst);
    this.keyExtractor = builder.resolveExtractor();
    this.clock = builder.clock;
    this.overflowBucket = new TokenBucket(this.burst, this.clock.millis());
  }

  /**
   * Creates a new {@link RateLimiter} builder.
   *
   * @return A new builder.
   */
  public static Builder builder() {
    return new Builder();
  }

  /**
   * Attempts to acquire one permit for the given bucket {@code key}.
   *
   * @param key Non-null partition key.
   * @return Acquisition decision with remaining permits and retry delay.
   */
  public RateLimitDecision tryAcquire(String key) {
    Objects.requireNonNull(key, "key must not be null");
    String normalized = normalizeKey(key);
    long now = clock.millis();
    TokenBucket bucket = getOrCreateBucket(normalized, now);
    return bucket.tryAcquire(now, burst, tokensPerMilli);
  }

  /**
   * Attempts to acquire one permit using the configured request key extractor.
   *
   * @param request Incoming HTTP request.
   * @return Acquisition decision.
   */
  public RateLimitDecision tryAcquire(KestrelRequest request) {
    Objects.requireNonNull(request, "request must not be null");
    String key = keyExtractor.apply(request);
    return tryAcquire(key == null ? "unknown" : key);
  }

  private static String normalizeKey(String key) {
    String trimmed = key.trim();
    if (trimmed.isEmpty()) {
      return "unknown";
    }
    if (trimmed.length() <= MAX_KEY_LENGTH) {
      return trimmed;
    }
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      byte[] hash = digest.digest(trimmed.getBytes(StandardCharsets.UTF_8));
      return "sha256:" + HexFormat.of().formatHex(hash);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 algorithm unavailable", e);
    }
  }

  /**
   * Enforces this rate limiter on {@code request} and writes {@code X-RateLimit-*} headers (plus
   * {@code Retry-After} and HTTP 429 RFC 9457 {@link ProblemDetail} when rejected).
   *
   * @param request Incoming HTTP request.
   * @param response HTTP response.
   * @return {@code true} if the request is permitted; {@code false} if 429 was sent.
   */
  public boolean enforce(KestrelRequest request, KestrelResponse response) {
    Objects.requireNonNull(request, "request must not be null");
    Objects.requireNonNull(response, "response must not be null");
    RateLimitDecision decision = tryAcquire(request);
    writeRateLimitHeaders(response, decision);
    if (decision.allowed()) {
      return true;
    }
    writeTooManyRequests(response, decision);
    return false;
  }

  /**
   * Enforces this rate limiter on {@code request} and writes {@code X-RateLimit-*} headers,
   * throwing {@link RateLimitExceededException} (with {@code Retry-After} header set) if rejected.
   *
   * @param request Incoming HTTP request.
   * @param response HTTP response.
   * @throws RateLimitExceededException If the request exceeds the rate limit.
   */
  public void enforceOrThrow(KestrelRequest request, KestrelResponse response) {
    Objects.requireNonNull(request, "request must not be null");
    Objects.requireNonNull(response, "response must not be null");
    RateLimitDecision decision = tryAcquire(request);
    writeRateLimitHeaders(response, decision);
    if (!decision.allowed()) {
      long retrySeconds = retryAfterSeconds(decision);
      response.header(HttpHeaderNames.RETRY_AFTER, String.valueOf(retrySeconds));
      throw new RateLimitExceededException(
          "Rate limit exceeded. Retry after " + retrySeconds + "s", decision);
    }
  }

  /**
   * Returns a {@link KestrelFilter} enforcing this rate limiter before invoking {@code
   * chain.next()}.
   *
   * @return Configured {@link KestrelFilter}.
   */
  public KestrelFilter asFilter() {
    return filter(this);
  }

  /**
   * Creates a {@link KestrelFilter} enforcing {@code limiter}.
   *
   * @param limiter Rate limiter instance.
   * @return Configured {@link KestrelFilter}.
   */
  public static KestrelFilter filter(RateLimiter limiter) {
    Objects.requireNonNull(limiter, "limiter must not be null");
    return (req, res, chain) -> {
      if (limiter.enforce(req, res)) {
        chain.next();
      }
    };
  }

  /**
   * Returns an {@link ExceptionMapper} mapping {@link RateLimitExceededException} to HTTP 429 RFC
   * 9457 {@link ProblemDetail} with {@code Retry-After} and {@code X-RateLimit-*} headers.
   *
   * @return Rate-limit {@link ExceptionMapper}.
   */
  public static ExceptionMapper exceptionMapper() {
    return (throwable, req, res) -> {
      if (throwable instanceof RateLimitExceededException exceeded) {
        RateLimitDecision decision = exceeded.decision();
        writeRateLimitHeaders(res, String.valueOf(decision.limit()), decision);
        writeTooManyRequests(res, decision);
        return true;
      }
      return false;
    };
  }

  /** Returns the configured permits per period. */
  public int permits() {
    return permits;
  }

  /** Returns the configured maximum burst capacity. */
  public int burst() {
    return burst;
  }

  /** Returns the configured refill period. */
  public Duration period() {
    return period;
  }

  /** Returns the configured maximum number of tracked partition keys. */
  public int maxTrackedKeys() {
    return maxTrackedKeys;
  }

  /** Returns the current number of tracked partition keys. */
  public int trackedKeyCount() {
    return buckets.size();
  }

  private TokenBucket getOrCreateBucket(String key, long nowMillis) {
    TokenBucket existing = buckets.get(key);
    if (existing != null) {
      return existing;
    }
    if (buckets.size() >= maxTrackedKeys
        && nowMillis - lastEvictionMillis.get() < evictionCooldownMillis) {
      return overflowBucket;
    }
    evictionLock.lock();
    try {
      existing = buckets.get(key);
      if (existing != null) {
        return existing;
      }
      if (buckets.size() >= maxTrackedKeys) {
        if (nowMillis - lastEvictionMillis.get() >= evictionCooldownMillis) {
          evictStaleBuckets(nowMillis);
          lastEvictionMillis.set(nowMillis);
        }
      }
      if (buckets.size() >= maxTrackedKeys) {
        return overflowBucket;
      }
      return buckets.computeIfAbsent(key, ignored -> new TokenBucket(burst, nowMillis));
    } finally {
      evictionLock.unlock();
    }
  }

  private void evictStaleBuckets(long nowMillis) {
    Iterator<Map.Entry<String, TokenBucket>> it = buckets.entrySet().iterator();
    while (it.hasNext()) {
      Map.Entry<String, TokenBucket> entry = it.next();
      if (nowMillis - entry.getValue().lastRefillMillis() >= staleThresholdMillis) {
        it.remove();
      }
    }
  }

  private void writeRateLimitHeaders(KestrelResponse response, RateLimitDecision decision) {
    writeRateLimitHeaders(response, burstHeaderValue, decision);
  }

  private static void writeRateLimitHeaders(
      KestrelResponse response, String limitHeaderValue, RateLimitDecision decision) {
    response.header(HEADER_LIMIT, limitHeaderValue);
    response.header(HEADER_REMAINING, String.valueOf(decision.remaining()));
  }

  private static long retryAfterSeconds(RateLimitDecision decision) {
    return Math.max(1L, (long) Math.ceil(decision.retryAfter().toMillis() / 1000.0d));
  }

  private static void writeTooManyRequests(KestrelResponse response, RateLimitDecision decision) {
    long retrySeconds = retryAfterSeconds(decision);
    response.header(HttpHeaderNames.RETRY_AFTER, String.valueOf(retrySeconds));
    response.problem(
        ProblemDetail.tooManyRequests("Rate limit exceeded. Retry after " + retrySeconds + "s"));
  }

  private static String extractIpKey(KestrelRequest request) {
    return request.remoteAddress().orElse("unknown");
  }

  private static String extractForwardedIpKey(KestrelRequest request, int trustedProxyHops) {
    List<String> headerValues = request.headers(HttpHeaderNames.X_FORWARDED_FOR);
    if (!headerValues.isEmpty()) {
      List<String> entries = new ArrayList<>();
      for (String raw : headerValues) {
        String trimmed = raw.trim();
        if (!trimmed.isEmpty()) {
          entries.addAll(parseForwardedEntries(trimmed));
        }
      }
      if (!entries.isEmpty()) {
        int index = Math.max(0, entries.size() - trustedProxyHops);
        return entries.get(index);
      }
    }
    return request.remoteAddress().orElse("unknown");
  }

  private static List<String> parseForwardedEntries(String raw) {
    List<String> entries = new ArrayList<>();
    int start = 0;
    int len = raw.length();
    while (start <= len) {
      int comma = raw.indexOf(',', start);
      int end = comma < 0 ? len : comma;
      String entry = raw.substring(start, end).trim();
      if (!entry.isEmpty()) {
        entries.add(entry);
      }
      if (comma < 0) {
        break;
      }
      start = comma + 1;
    }
    return entries;
  }

  private static String extractPrincipalKey() {
    try {
      return SecurityPrincipalLookup.currentSubject().orElse("anonymous");
    } catch (NoClassDefFoundError ignored) {
      return "anonymous";
    }
  }

  /** Fluent builder for {@link RateLimiter}. */
  public static final class Builder {

    private int permits;
    private int burst;
    private @org.jspecify.annotations.Nullable Duration period;
    private int maxTrackedKeys = 10_000;
    private RateLimitKey key = RateLimitKey.IP;
    private int trustedProxyHops;
    private @org.jspecify.annotations.Nullable String headerName;
    private @org.jspecify.annotations.Nullable Function<KestrelRequest, String> customExtractor;
    private Clock clock = Clock.systemUTC();

    private Builder() {}

    /** Sets the sustained permit rate per {@link #period(Duration)} ({@code >= 1}). */
    public Builder permits(int permits) {
      if (permits < 1) {
        throw new IllegalArgumentException("permits must be >= 1");
      }
      this.permits = permits;
      return this;
    }

    /** Sets the refill window duration (must be positive and at least 1ms). */
    public Builder period(Duration period) {
      Objects.requireNonNull(period, "period must not be null");
      if (period.isZero() || period.isNegative() || period.toMillis() < 1L) {
        throw new IllegalArgumentException("period must be >= 1ms");
      }
      this.period = period;
      return this;
    }

    /** Sets the maximum burst capacity ({@code >= 1}; defaults to {@code permits}). */
    public Builder burst(int burst) {
      if (burst < 1) {
        throw new IllegalArgumentException("burst must be >= 1");
      }
      this.burst = burst;
      return this;
    }

    /** Sets the maximum number of tracked partition keys ({@code >= 1}, default {@code 10_000}). */
    public Builder maxTrackedKeys(int maxTrackedKeys) {
      if (maxTrackedKeys < 1) {
        throw new IllegalArgumentException("maxTrackedKeys must be >= 1");
      }
      this.maxTrackedKeys = maxTrackedKeys;
      return this;
    }

    /**
     * Sets a built-in {@link RateLimitKey} strategy (use {@link #keyHeader(String)} for HEADER).
     */
    public Builder key(RateLimitKey key) {
      Objects.requireNonNull(key, "key must not be null");
      if (key == RateLimitKey.HEADER) {
        throw new IllegalArgumentException("Use keyHeader(String) for RateLimitKey.HEADER");
      }
      this.key = key;
      this.customExtractor = null;
      return this;
    }

    /** Configures {@link RateLimitKey#HEADER} using the specified request header name. */
    public Builder keyHeader(String headerName) {
      if (headerName == null || headerName.isBlank()) {
        throw new IllegalArgumentException("headerName must not be null or blank");
      }
      this.key = RateLimitKey.HEADER;
      this.headerName = headerName.trim();
      this.customExtractor = null;
      return this;
    }

    /** Sets a custom partition key extractor function. */
    public Builder keyExtractor(Function<KestrelRequest, String> keyExtractor) {
      this.customExtractor = Objects.requireNonNull(keyExtractor, "keyExtractor must not be null");
      return this;
    }

    /** Sets the {@link Clock} used for token refill and stale-bucket eviction. */
    public Builder clock(Clock clock) {
      this.clock = Objects.requireNonNull(clock, "clock must not be null");
      return this;
    }

    /**
     * Configures the number of trusted reverse-proxy hops when extracting the client IP from {@code
     * X-Forwarded-For} right-to-left (default {@code 0} to ignore {@code X-Forwarded-For} and use
     * {@link KestrelRequest#remoteAddress()}).
     */
    public Builder trustedProxyHops(int trustedProxyHops) {
      if (trustedProxyHops < 0) {
        throw new IllegalArgumentException("trustedProxyHops must be >= 0");
      }
      this.trustedProxyHops = trustedProxyHops;
      return this;
    }

    /**
     * Enables trusting {@code X-Forwarded-For} when partitioning by {@link RateLimitKey#IP}
     * (default {@code false} to prevent client header spoofing). Equivalent to {@link
     * #trustedProxyHops(int) trustedProxyHops(trustForwardedFor ? 1 : 0)}.
     */
    public Builder trustForwardedFor(boolean trustForwardedFor) {
      return trustedProxyHops(trustForwardedFor ? 1 : 0);
    }

    /** Builds the configured {@link RateLimiter}. */
    public RateLimiter build() {
      if (permits < 1) {
        throw new IllegalStateException("permits must be configured (>= 1)");
      }
      if (period == null) {
        throw new IllegalStateException("period must be configured");
      }
      return new RateLimiter(this);
    }

    private Function<KestrelRequest, String> resolveExtractor() {
      if (customExtractor != null) {
        return customExtractor;
      }
      return switch (key) {
        case IP -> {
          if (trustedProxyHops == 0) {
            yield RateLimiter::extractIpKey;
          }
          int hops = trustedProxyHops;
          yield req -> extractForwardedIpKey(req, hops);
        }
        case PRINCIPAL -> req -> extractPrincipalKey();
        case HEADER -> {
          String targetHeader = Objects.requireNonNull(headerName);
          yield req ->
              req.header(targetHeader)
                  .map(String::trim)
                  .filter(v -> !v.isEmpty())
                  .orElse("missing");
        }
        case GLOBAL -> req -> "global";
      };
    }
  }
}
