package io.kestrel.logging;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

import io.kestrel.FilterChain;
import io.kestrel.KestrelFilter;
import io.kestrel.KestrelRequest;
import io.kestrel.KestrelResponse;
import io.kestrel.TraceContext;

import org.jspecify.annotations.Nullable;

/**
 * Opt-in {@link KestrelFilter} that emits structured HTTP access logs correlated with {@link
 * TraceContext#currentTraceId()} and redacts sensitive headers.
 */
public final class AccessLogFilter implements KestrelFilter {

  /** Logger name used for structured HTTP access logs. */
  public static final String LOGGER_NAME = "io.kestrel.access";

  private static final System.Logger DEFAULT_LOGGER = System.getLogger(LOGGER_NAME);
  private static final List<String> DEFAULT_EXCLUDE_PREFIXES = List.of("/observe/health");
  private static final Set<String> SENSITIVE_HEADERS =
      Set.of("authorization", "proxy-authorization", "cookie", "set-cookie");

  private final List<String> excludePrefixes;
  private final List<String> includeHeaders;
  private final System.Logger logger;

  private AccessLogFilter(
      List<String> excludePrefixes, List<String> includeHeaders, System.Logger logger) {
    this.excludePrefixes = List.copyOf(excludePrefixes);
    this.includeHeaders = List.copyOf(includeHeaders);
    this.logger = logger;
  }

  /**
   * Returns an {@link AccessLogFilter} with default settings (excludes {@code /observe/health*}).
   *
   * @return Default {@link AccessLogFilter}.
   */
  public static AccessLogFilter defaults() {
    return builder().build();
  }

  /**
   * Creates a new {@link Builder} pre-configured to exclude {@code /observe/health*}.
   *
   * @return A new {@link Builder}.
   */
  public static Builder builder() {
    return new Builder();
  }

  /**
   * Returns whether {@code headerName} is treated as sensitive and always redacted in access logs.
   *
   * @param headerName Header name to inspect.
   * @return {@code true} if the header is sensitive.
   */
  public static boolean isSensitiveHeader(String headerName) {
    Objects.requireNonNull(headerName, "headerName must not be null");
    return SENSITIVE_HEADERS.contains(headerName.trim().toLowerCase(Locale.ROOT));
  }

  /**
   * Returns the immutable list of excluded path prefixes.
   *
   * @return Excluded path prefixes.
   */
  public List<String> excludePrefixes() {
    return excludePrefixes;
  }

  /**
   * Returns the immutable list of additional request header names included in access logs.
   *
   * @return Included header names.
   */
  public List<String> includeHeaders() {
    return includeHeaders;
  }

  @Override
  public void filter(KestrelRequest request, KestrelResponse response, FilterChain chain) {
    String path = request.path();
    if (isExcluded(path)) {
      chain.next();
      return;
    }
    long startNanos = System.nanoTime();
    Throwable failure = null;
    try {
      chain.next();
    } catch (Throwable thrown) {
      failure = thrown;
      throw thrown;
    } finally {
      long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
      int status = resolveStatus(response, failure);
      logAccess(request, path, status, durationMs, failure);
    }
  }

  private void logAccess(
      KestrelRequest request,
      String path,
      int status,
      long durationMs,
      @Nullable Throwable failure) {
    System.Logger.Level level = resolveLevel(status);
    if (!logger.isLoggable(level)) {
      return;
    }
    StringBuilder msg = new StringBuilder(128);
    msg.append("method=").append(request.method());
    msg.append(" path=").append(sanitize(path));
    msg.append(" status=").append(status);
    msg.append(" durationMs=").append(durationMs);
    msg.append(" traceId=").append(TraceContext.currentTraceId());
    appendIncludedHeaders(msg, request);
    if (failure != null) {
      logger.log(level, msg.toString(), failure);
    } else {
      logger.log(level, msg.toString());
    }
  }

  private void appendIncludedHeaders(StringBuilder msg, KestrelRequest request) {
    for (String headerName : includeHeaders) {
      String value = request.header(headerName).orElse(null);
      if (value != null) {
        String rendered = isSensitiveHeader(headerName) ? "[REDACTED]" : sanitize(value);
        msg.append(' ').append(headerName).append('=').append(rendered);
      }
    }
  }

  private boolean isExcluded(String path) {
    for (String prefix : excludePrefixes) {
      if (matchesPrefix(prefix, path)) {
        return true;
      }
    }
    return false;
  }

  private static boolean matchesPrefix(String prefix, String path) {
    if ("/".equals(prefix)) {
      return true;
    }
    return path.equals(prefix) || path.startsWith(prefix + "/");
  }

  private static int resolveStatus(KestrelResponse response, @Nullable Throwable failure) {
    int code = response.statusCode();
    if (failure != null) {
      return code >= 400 ? code : 500;
    }
    return code > 0 ? code : 200;
  }

  private static System.Logger.Level resolveLevel(int status) {
    if (status >= 500) {
      return System.Logger.Level.ERROR;
    }
    if (status >= 400) {
      return System.Logger.Level.WARNING;
    }
    return System.Logger.Level.INFO;
  }

  private static String sanitize(String value) {
    return value.replace('\r', ' ').replace('\n', ' ');
  }

  private static String normalizePrefix(String rawPrefix) {
    String trimmed = rawPrefix.trim();
    if (trimmed.isEmpty()) {
      throw new IllegalArgumentException("excludePrefix must not be blank");
    }
    String normalized = trimmed.startsWith("/") ? trimmed : "/" + trimmed;
    if (normalized.endsWith("/*")) {
      normalized = normalized.substring(0, normalized.length() - 2);
    }
    while (normalized.length() > 1 && normalized.endsWith("/")) {
      normalized = normalized.substring(0, normalized.length() - 1);
    }
    return normalized.isEmpty() ? "/" : normalized;
  }

  /** Fluent builder for configuring an {@link AccessLogFilter}. */
  public static final class Builder {

    private final List<String> excludePrefixes = new ArrayList<>(DEFAULT_EXCLUDE_PREFIXES);
    private final List<String> includeHeaders = new ArrayList<>();
    private System.Logger logger = DEFAULT_LOGGER;

    private Builder() {}

    /**
     * Excludes requests matching {@code prefix} (segment-boundary match) from access logging.
     *
     * @param prefix Path prefix to exclude (e.g. {@code "/observe/health"}).
     * @return This builder.
     */
    public Builder excludePrefix(String prefix) {
      Objects.requireNonNull(prefix, "prefix must not be null");
      excludePrefixes.add(normalizePrefix(prefix));
      return this;
    }

    /**
     * Clears all excluded path prefixes, including the default {@code /observe/health} exclusion.
     *
     * @return This builder.
     */
    public Builder clearExcludedPrefixes() {
      excludePrefixes.clear();
      return this;
    }

    /**
     * Includes the specified request header in access logs when present (sensitive headers such as
     * {@code Authorization} and {@code Cookie} are always logged as {@code [REDACTED]}).
     *
     * @param headerName Header name to include.
     * @return This builder.
     */
    public Builder includeHeader(String headerName) {
      Objects.requireNonNull(headerName, "headerName must not be null");
      String trimmed = headerName.trim();
      if (trimmed.isEmpty()) {
        throw new IllegalArgumentException("headerName must not be blank");
      }
      includeHeaders.add(trimmed);
      return this;
    }

    Builder logger(System.Logger logger) {
      this.logger = Objects.requireNonNull(logger, "logger must not be null");
      return this;
    }

    /**
     * Builds an immutable {@link AccessLogFilter}.
     *
     * @return The configured {@link AccessLogFilter}.
     */
    public AccessLogFilter build() {
      return new AccessLogFilter(excludePrefixes, includeHeaders, logger);
    }
  }
}
