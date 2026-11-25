package io.kestrel.httpclient;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import io.kestrel.Config;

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

  private HttpClientConfig(Builder builder) {
    this.baseUrl = normalizeBaseUrl(builder.baseUrl);
    this.connectTimeout = builder.connectTimeout;
    this.requestTimeout = builder.requestTimeout;
    this.defaultHeaders = Collections.unmodifiableMap(new LinkedHashMap<>(builder.defaultHeaders));
    this.propagateTraceContext = builder.propagateTraceContext;
    this.followRedirects = builder.followRedirects;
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
    Config scoped = config.prefixed(prefix);
    Builder builder = builder();
    scoped.getString("base-url").ifPresent(builder::baseUrl);
    scoped.getDuration("connect-timeout").ifPresent(builder::connectTimeout);
    scoped.getDuration("request-timeout").ifPresent(builder::requestTimeout);
    scoped.getBoolean("propagate-trace-context").ifPresent(builder::propagateTraceContext);
    scoped.getBoolean("follow-redirects").ifPresent(builder::followRedirects);
    return builder.build();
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
