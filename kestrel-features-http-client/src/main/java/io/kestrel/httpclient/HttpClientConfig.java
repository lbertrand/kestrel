package io.kestrel.httpclient;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import io.kestrel.Config;
import io.kestrel.concurrency.Bulkhead;

import org.jspecify.annotations.Nullable;

/** Immutable configuration for {@link KestrelHttpClient}. */
public final class HttpClientConfig {

  private static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(5);
  private static final Duration DEFAULT_REQUEST_TIMEOUT = Duration.ofSeconds(30);

  private final @Nullable String baseUrl;
  private final Duration connectTimeout;
  private final Duration requestTimeout;
  private final Map<String, String> defaultHeaders;
  private final boolean propagateTraceContext;
  private final boolean followRedirects;
  private final @Nullable RetryPolicy retryPolicy;
  private final @Nullable CircuitBreaker circuitBreaker;
  private final @Nullable Bulkhead bulkhead;

  private HttpClientConfig(Builder builder) {
    this.baseUrl = normalizeBaseUrl(builder.baseUrl);
    this.connectTimeout = builder.connectTimeout;
    this.requestTimeout = builder.requestTimeout;
    this.defaultHeaders = Collections.unmodifiableMap(new LinkedHashMap<>(builder.defaultHeaders));
    this.propagateTraceContext = builder.propagateTraceContext;
    this.followRedirects = builder.followRedirects;
    this.retryPolicy = builder.retryPolicy;
    this.circuitBreaker = builder.circuitBreaker;
    this.bulkhead = builder.bulkhead;
  }

  /** Creates a new {@link Builder} with production defaults. */
  public static Builder builder() {
    return new Builder();
  }

  /**
   * Builds an {@link HttpClientConfig} from {@link Config} under {@code prefix}.
   *
   * <p>Supported keys: {@code base-url}, {@code connect-timeout}, {@code request-timeout}, {@code
   * propagate-trace-context}, and {@code follow-redirects}.
   */
  public static HttpClientConfig fromConfig(Config config, String prefix) {
    Objects.requireNonNull(config, "config must not be null");
    Objects.requireNonNull(prefix, "prefix must not be null");
    return builder().applyConfig(config, prefix).build();
  }

  public @Nullable String baseUrl() {
    return baseUrl;
  }

  public Duration connectTimeout() {
    return connectTimeout;
  }

  public Duration requestTimeout() {
    return requestTimeout;
  }

  public Map<String, String> defaultHeaders() {
    return defaultHeaders;
  }

  public boolean propagateTraceContext() {
    return propagateTraceContext;
  }

  public boolean followRedirects() {
    return followRedirects;
  }

  /** Returns the optional client-wide {@link RetryPolicy}, or {@code null} if none. */
  public @Nullable RetryPolicy retryPolicy() {
    return retryPolicy;
  }

  /** Returns the optional {@link CircuitBreaker}, or {@code null} if none. */
  public @Nullable CircuitBreaker circuitBreaker() {
    return circuitBreaker;
  }

  /** Returns the optional {@link Bulkhead}, or {@code null} if none. */
  public @Nullable Bulkhead bulkhead() {
    return bulkhead;
  }

  private static @Nullable String normalizeBaseUrl(@Nullable String raw) {
    if (raw == null) {
      return null;
    }
    String trimmed = raw.trim();
    if (trimmed.isEmpty()) {
      throw new IllegalArgumentException("baseUrl must not be blank");
    }
    while (trimmed.length() > 1 && trimmed.endsWith("/")) {
      trimmed = trimmed.substring(0, trimmed.length() - 1);
    }
    return trimmed;
  }

  /** Fluent builder for {@link HttpClientConfig}. */
  public static final class Builder {

    private @Nullable String baseUrl;
    private Duration connectTimeout = DEFAULT_CONNECT_TIMEOUT;
    private Duration requestTimeout = DEFAULT_REQUEST_TIMEOUT;
    private final Map<String, String> defaultHeaders = new LinkedHashMap<>();
    private boolean propagateTraceContext = true;
    private boolean followRedirects = true;
    private @Nullable RetryPolicy retryPolicy;
    private @Nullable CircuitBreaker circuitBreaker;
    private @Nullable Bulkhead bulkhead;

    private Builder() {}

    public Builder baseUrl(@Nullable String baseUrl) {
      this.baseUrl = baseUrl;
      return this;
    }

    public Builder connectTimeout(Duration connectTimeout) {
      this.connectTimeout = validatePositive(connectTimeout, "connectTimeout");
      return this;
    }

    public Builder requestTimeout(Duration requestTimeout) {
      this.requestTimeout = validatePositive(requestTimeout, "requestTimeout");
      return this;
    }

    public Builder defaultHeader(String name, String value) {
      Objects.requireNonNull(name, "name must not be null");
      Objects.requireNonNull(value, "value must not be null");
      this.defaultHeaders.put(name, value);
      return this;
    }

    public Builder propagateTraceContext(boolean propagateTraceContext) {
      this.propagateTraceContext = propagateTraceContext;
      return this;
    }

    public Builder followRedirects(boolean followRedirects) {
      this.followRedirects = followRedirects;
      return this;
    }

    /** Configures a client-wide {@link RetryPolicy}. */
    public Builder retryPolicy(@Nullable RetryPolicy retryPolicy) {
      this.retryPolicy = retryPolicy;
      return this;
    }

    /** Configures a client-wide {@link CircuitBreaker}. */
    public Builder circuitBreaker(@Nullable CircuitBreaker circuitBreaker) {
      this.circuitBreaker = circuitBreaker;
      return this;
    }

    /** Configures a client-wide {@link Bulkhead}. */
    public Builder bulkhead(@Nullable Bulkhead bulkhead) {
      this.bulkhead = bulkhead;
      return this;
    }

    /** Applies configuration keys under {@code prefix} onto this builder. */
    public Builder applyConfig(Config config, String prefix) {
      Objects.requireNonNull(config, "config must not be null");
      Objects.requireNonNull(prefix, "prefix must not be null");
      HttpClientConfigLoader.applyConfig(this, config, prefix);
      return this;
    }

    public HttpClientConfig build() {
      return new HttpClientConfig(this);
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
