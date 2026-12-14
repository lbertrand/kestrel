package io.kestrel.http;

import java.io.OutputStream;
import java.util.List;

import io.kestrel.FilterChain;
import io.kestrel.KestrelFilter;
import io.kestrel.KestrelRequest;
import io.kestrel.KestrelResponse;
import io.kestrel.media.MediaWriter;

import org.jspecify.annotations.Nullable;

/**
 * {@link KestrelFilter} applying {@code Cache-Control} headers, automatic SHA-256 {@link ETag}
 * generation, and RFC 9110 {@code If-None-Match} {@code 304 Not Modified} short-circuiting for
 * {@code GET}/{@code HEAD} requests.
 */
public final class ConditionalGetFilter implements KestrelFilter {

  private static final int DEFAULT_MAX_CAPTURE_BYTES = 4 * 1024 * 1024;

  private final @Nullable CacheControl cacheControl;
  private final boolean etagEnabled;
  private final int maxCaptureBytes;
  private final @Nullable String routeMethod;
  private final @Nullable List<String> routeSegments;
  private final @Nullable String pathPrefix;

  private ConditionalGetFilter(Builder builder) {
    this.cacheControl = builder.cacheControl;
    this.etagEnabled = builder.etagEnabled;
    this.maxCaptureBytes = builder.maxCaptureBytes;
    this.routeMethod = builder.routeMethod;
    this.routeSegments = builder.routeSegments;
    this.pathPrefix = builder.pathPrefix;
  }

  /** Creates a new {@link ConditionalGetFilter} builder. */
  public static Builder builder() {
    return new Builder();
  }

  @Override
  public void filter(KestrelRequest request, KestrelResponse response, FilterChain chain) {
    if (!matchesScope(request) || !isGetOrHead(request)) {
      chain.next();
      return;
    }
    if (!etagEnabled) {
      if (cacheControl == null) {
        chain.next();
        return;
      }
      chain.next(request, new CacheControlHeaderResponse(response, cacheControl.toHeaderValue()));
      return;
    }
    KestrelResponse target =
        cacheControl == null
            ? response
            : new CacheControlHeaderResponse(response, cacheControl.toHeaderValue());
    CapturingResponse captured = CapturingResponse.wrapping(target, maxCaptureBytes);
    chain.next(request, captured);
    if (captured.isPassThrough()) {
      return;
    }
    applyCachingAndFlush(request, target, captured);
  }

  private static boolean isGetOrHead(KestrelRequest request) {
    String method = request.method();
    return "GET".equalsIgnoreCase(method) || "HEAD".equalsIgnoreCase(method);
  }

  private void applyCachingAndFlush(
      KestrelRequest request, KestrelResponse response, CapturingResponse captured) {
    int status = captured.statusCode();
    applyCacheControl(captured, status);
    int bodyLen = captured.capturedBodyLength();
    if (etagEnabled && status == 200) {
      Etag etag = resolveEtag(captured, bodyLen);
      if (etag != null && etag.matches(request)) {
        captured.removeHeader(HttpHeaderNames.CONTENT_TYPE);
        captured.removeHeader(HttpHeaderNames.CONTENT_LENGTH);
        captured.removeHeader(HttpHeaderNames.CONTENT_ENCODING);
        captured.status(304);
        captured.flushBytesTo(response, new byte[0]);
        return;
      }
    }
    captured.flushTo(response);
  }

  private static boolean isCacheableStatus(int status) {
    return (status >= 200 && status < 300) || status == 304;
  }

  private void applyCacheControl(CapturingResponse captured, int status) {
    if (cacheControl != null
        && isCacheableStatus(status)
        && !captured.hasHeader(HttpHeaderNames.CACHE_CONTROL)) {
      captured.header(HttpHeaderNames.CACHE_CONTROL, cacheControl.toHeaderValue());
    }
  }

  private static final class CacheControlHeaderResponse implements KestrelResponse {

    private final KestrelResponse delegate;
    private final String cacheControlValue;
    private int statusCode = 200;
    private boolean cacheControlHandled;

    private CacheControlHeaderResponse(KestrelResponse delegate, String cacheControlValue) {
      this.delegate = delegate;
      this.cacheControlValue = cacheControlValue;
    }

    @Override
    public int statusCode() {
      return statusCode;
    }

    @Override
    public KestrelResponse status(int code) {
      this.statusCode = code;
      delegate.status(code);
      return this;
    }

    @Override
    public KestrelResponse header(String name, String value) {
      if (HttpHeaderNames.CACHE_CONTROL.equalsIgnoreCase(name)) {
        cacheControlHandled = true;
      }
      delegate.header(name, value);
      return this;
    }

    @Override
    public OutputStream outputStream() {
      ensureCacheControlHeader();
      return delegate.outputStream();
    }

    @Override
    public void send() {
      ensureCacheControlHeader();
      delegate.send();
    }

    @Override
    public void send(String body) {
      ensureCacheControlHeader();
      delegate.send(body);
    }

    @Override
    public void send(byte[] body, int offset, int length) {
      ensureCacheControlHeader();
      delegate.send(body, offset, length);
    }

    @Override
    public <T> void send(T body, MediaWriter<T> writer) {
      ensureCacheControlHeader();
      delegate.send(body, writer);
    }

    private void ensureCacheControlHeader() {
      if (!cacheControlHandled && isCacheableStatus(statusCode)) {
        cacheControlHandled = true;
        delegate.header(HttpHeaderNames.CACHE_CONTROL, cacheControlValue);
      }
    }
  }

  private static @Nullable Etag resolveEtag(CapturingResponse captured, int bodyLength) {
    String existingHeader = captured.firstHeader(HttpHeaderNames.ETAG);
    if (existingHeader != null) {
      return Etag.tryParse(existingHeader);
    }
    if (bodyLength == 0) {
      return null;
    }
    Etag etag = Etag.fromBytes(captured.rawBodyBuffer(), 0, bodyLength);
    captured.header(HttpHeaderNames.ETAG, etag.value());
    return etag;
  }

  private boolean matchesScope(KestrelRequest request) {
    if (routeMethod != null && routeSegments != null) {
      return routeMethod.equalsIgnoreCase(request.method())
          && RoutePathMatcher.matchesSegments(routeSegments, request.path());
    }
    if (pathPrefix != null) {
      return RoutePathMatcher.matchesPrefix(pathPrefix, request.path());
    }
    return true;
  }

  /** Fluent builder for {@link ConditionalGetFilter}. */
  public static final class Builder {

    private @Nullable CacheControl cacheControl;
    private boolean etagEnabled = true;
    private int maxCaptureBytes = DEFAULT_MAX_CAPTURE_BYTES;
    private @Nullable String routeMethod;
    private @Nullable List<String> routeSegments;
    private @Nullable String pathPrefix;

    private Builder() {}

    /**
     * Sets the maximum captured response body size in bytes before switching to pass-through
     * streaming (default 4 MiB).
     */
    public Builder maxCaptureBytes(int maxCaptureBytes) {
      if (maxCaptureBytes <= 0) {
        throw new IllegalArgumentException("maxCaptureBytes must be > 0");
      }
      this.maxCaptureBytes = maxCaptureBytes;
      return this;
    }

    /** Sets the default {@link CacheControl} header policy to emit when absent. */
    public Builder cacheControl(@Nullable CacheControl cacheControl) {
      this.cacheControl = cacheControl;
      return this;
    }

    /** Enables or disables automatic SHA-256 {@link ETag} computation (default {@code true}). */
    public Builder etag(boolean etagEnabled) {
      this.etagEnabled = etagEnabled;
      return this;
    }

    /** Restricts this filter to a single route method and path pattern. */
    public Builder forRoute(String method, String pathPattern) {
      this.routeMethod = RoutePathMatcher.requireNonBlank(method, "method");
      this.routeSegments = RoutePathMatcher.splitSegments(pathPattern);
      this.pathPrefix = null;
      return this;
    }

    /** Restricts this filter to requests whose path starts with {@code prefix}. */
    public Builder forPathPrefix(String prefix) {
      this.pathPrefix = RoutePathMatcher.normalizePrefix(prefix);
      this.routeMethod = null;
      this.routeSegments = null;
      return this;
    }

    /** Builds the {@link ConditionalGetFilter}. */
    public ConditionalGetFilter build() {
      return new ConditionalGetFilter(this);
    }
  }
}
