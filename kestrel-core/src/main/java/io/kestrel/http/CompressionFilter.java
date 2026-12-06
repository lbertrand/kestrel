package io.kestrel.http;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPOutputStream;

import io.kestrel.FilterChain;
import io.kestrel.KestrelFilter;
import io.kestrel.KestrelRequest;
import io.kestrel.KestrelResponse;
import io.kestrel.MimeTypes;
import io.kestrel.exception.MediaMappingException;

import org.jspecify.annotations.Nullable;

/**
 * {@link KestrelFilter} negotiating HTTP response compression ({@code gzip} / {@code deflate}) via
 * {@code Accept-Encoding}, enforcing minimum byte thresholds, skipping SSE/empty/pre-encoded
 * payloads, and emitting {@code Vary: Accept-Encoding}.
 */
public final class CompressionFilter implements KestrelFilter {

  private static final int DEFAULT_MIN_BYTES = 1024;
  private static final Set<String> DEFAULT_COMPRESSIBLE_TYPES =
      Set.of(
          MimeTypes.APPLICATION_JSON,
          MimeTypes.APPLICATION_PROBLEM_JSON,
          MimeTypes.APPLICATION_JAVASCRIPT,
          MimeTypes.APPLICATION_XML,
          "image/svg+xml");

  private final int minResponseBytes;
  private final boolean gzipEnabled;
  private final boolean deflateEnabled;
  private final Set<String> compressibleTypes;
  private final @Nullable String routeMethod;
  private final @Nullable List<String> routeSegments;
  private final @Nullable String pathPrefix;

  private CompressionFilter(Builder builder) {
    this.minResponseBytes = builder.minResponseBytes;
    this.gzipEnabled = builder.gzipEnabled;
    this.deflateEnabled = builder.deflateEnabled;
    this.compressibleTypes = Set.copyOf(builder.compressibleTypes);
    this.routeMethod = builder.routeMethod;
    this.routeSegments = builder.routeSegments;
    this.pathPrefix = builder.pathPrefix;
  }

  /**
   * Returns a {@link CompressionFilter} with default settings (1024-byte threshold, gzip/deflate).
   */
  public static CompressionFilter defaults() {
    return builder().build();
  }

  /** Creates a new {@link CompressionFilter} builder. */
  public static Builder builder() {
    return new Builder();
  }

  @Override
  public void filter(KestrelRequest request, KestrelResponse response, FilterChain chain) {
    if (!matchesScope(request)) {
      chain.next();
      return;
    }
    CapturingResponseWrapper captured = new CapturingResponseWrapper(response);
    chain.next(request, captured);
    if (captured.isPassThrough()) {
      return;
    }
    byte[] body = captured.capturedBody();
    String contentType = captured.headerValue(HttpHeaderNames.CONTENT_TYPE);
    if (!isEligibleForCompression(captured, body, contentType)) {
      captured.flushTo(response);
      return;
    }
    appendVaryAcceptEncoding(captured);
    String encoding = negotiateEncoding(request);
    if (encoding == null) {
      captured.flushBytesTo(response, body);
      return;
    }
    byte[] compressed = compress(body, encoding);
    captured.removeHeader(HttpHeaderNames.CONTENT_LENGTH);
    captured.header(HttpHeaderNames.CONTENT_ENCODING, encoding);
    captured.flushBytesTo(response, compressed);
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

  private boolean isEligibleForCompression(
      CapturingResponseWrapper captured, byte[] body, @Nullable String contentType) {
    int status = captured.statusCode();
    if (status < 200 || status == 204 || status == 304) {
      return false;
    }
    if (body.length == 0 || body.length < minResponseBytes) {
      return false;
    }
    if (captured.hasHeader(HttpHeaderNames.CONTENT_ENCODING)) {
      return false;
    }
    return isCompressibleMimeType(contentType);
  }

  private boolean isCompressibleMimeType(@Nullable String contentType) {
    if (contentType == null || contentType.isBlank()) {
      return false;
    }
    int semi = contentType.indexOf(';');
    String mediaType =
        (semi >= 0 ? contentType.substring(0, semi) : contentType).trim().toLowerCase(Locale.ROOT);
    if (MimeTypes.TEXT_EVENT_STREAM.equals(mediaType)) {
      return false;
    }
    return mediaType.startsWith("text/") || compressibleTypes.contains(mediaType);
  }

  private @Nullable String negotiateEncoding(KestrelRequest request) {
    double gzipQ = -1.0;
    double deflateQ = -1.0;
    for (String header : request.headers(HttpHeaderNames.ACCEPT_ENCODING)) {
      for (String item : header.split(",", -1)) {
        String trimmed = item.trim().toLowerCase(Locale.ROOT);
        int semi = trimmed.indexOf(';');
        String name = semi >= 0 ? trimmed.substring(0, semi).trim() : trimmed;
        double q = semi >= 0 ? parseQuality(trimmed.substring(semi + 1)) : 1.0;
        if ("gzip".equals(name)) {
          gzipQ = Math.max(gzipQ, q);
        } else if ("deflate".equals(name)) {
          deflateQ = Math.max(deflateQ, q);
        }
      }
    }
    return selectBestEncoding(gzipQ, deflateQ);
  }

  private @Nullable String selectBestEncoding(double gzipQ, double deflateQ) {
    boolean canGzip = gzipEnabled && gzipQ > 0.0;
    boolean canDeflate = deflateEnabled && deflateQ > 0.0;
    if (canGzip && canDeflate) {
      return gzipQ >= deflateQ ? "gzip" : "deflate";
    }
    if (canGzip) {
      return "gzip";
    }
    return canDeflate ? "deflate" : null;
  }

  private static double parseQuality(String params) {
    for (String part : params.split(";", -1)) {
      String p = part.trim();
      if (p.startsWith("q=")) {
        try {
          return Double.parseDouble(p.substring(2).trim());
        } catch (NumberFormatException ignored) {
          return 0.0;
        }
      }
    }
    return 1.0;
  }

  private static void appendVaryAcceptEncoding(CapturingResponseWrapper captured) {
    String existing = captured.headerValue(HttpHeaderNames.VARY);
    if (existing == null || existing.isBlank()) {
      captured.header(HttpHeaderNames.VARY, HttpHeaderNames.ACCEPT_ENCODING);
      return;
    }
    if (!existing.toLowerCase(Locale.ROOT).contains("accept-encoding")) {
      captured.removeHeader(HttpHeaderNames.VARY);
      captured.header(HttpHeaderNames.VARY, existing + ", " + HttpHeaderNames.ACCEPT_ENCODING);
    }
  }

  private static byte[] compress(byte[] input, String encoding) {
    ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(64, input.length / 2));
    try (OutputStream compressor =
        "gzip".equals(encoding) ? new GZIPOutputStream(out) : new DeflaterOutputStream(out)) {
      compressor.write(input);
    } catch (IOException e) {
      throw new MediaMappingException("Failed to compress HTTP response with " + encoding, e);
    }
    return out.toByteArray();
  }

  /** Fluent builder for {@link CompressionFilter}. */
  public static final class Builder {

    private int minResponseBytes = DEFAULT_MIN_BYTES;
    private boolean gzipEnabled = true;
    private boolean deflateEnabled = true;
    private Set<String> compressibleTypes = new LinkedHashSet<>(DEFAULT_COMPRESSIBLE_TYPES);
    private @Nullable String routeMethod;
    private @Nullable List<String> routeSegments;
    private @Nullable String pathPrefix;

    private Builder() {}

    /** Sets the minimum response body size in bytes before compression applies (default 1024). */
    public Builder minResponseBytes(int minResponseBytes) {
      if (minResponseBytes < 0) {
        throw new IllegalArgumentException("minResponseBytes must be >= 0");
      }
      this.minResponseBytes = minResponseBytes;
      return this;
    }

    /** Enables or disables {@code gzip} encoding (default {@code true}). */
    public Builder gzipEnabled(boolean gzipEnabled) {
      this.gzipEnabled = gzipEnabled;
      return this;
    }

    /** Enables or disables {@code deflate} encoding (default {@code true}). */
    public Builder deflateEnabled(boolean deflateEnabled) {
      this.deflateEnabled = deflateEnabled;
      return this;
    }

    /** Replaces the set of non-{@code text/*} compressible MIME types. */
    public Builder compressibleTypes(Set<String> types) {
      Objects.requireNonNull(types, "types must not be null");
      Set<String> normalized = new LinkedHashSet<>();
      for (String type : types) {
        normalized.add(type.trim().toLowerCase(Locale.ROOT));
      }
      this.compressibleTypes = normalized;
      return this;
    }

    /**
     * Restricts this filter to a single route method and path pattern (e.g., {@code
     * "/items/{id}"}).
     */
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

    /** Builds the {@link CompressionFilter}. */
    public CompressionFilter build() {
      return new CompressionFilter(this);
    }
  }
}
