package io.kestrel.http;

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
  private static final int DEFAULT_MAX_CAPTURE_BYTES = 4 * 1024 * 1024;
  private static final Set<String> DEFAULT_COMPRESSIBLE_TYPES =
      Set.of(
          MimeTypes.APPLICATION_JSON,
          MimeTypes.APPLICATION_PROBLEM_JSON,
          MimeTypes.APPLICATION_JAVASCRIPT,
          MimeTypes.APPLICATION_XML,
          "image/svg+xml");

  private final int minResponseBytes;
  private final int maxCaptureBytes;
  private final boolean gzipEnabled;
  private final boolean deflateEnabled;
  private final Set<String> compressibleTypes;
  private final @Nullable String routeMethod;
  private final @Nullable List<String> routeSegments;
  private final @Nullable String pathPrefix;

  private CompressionFilter(Builder builder) {
    this.minResponseBytes = builder.minResponseBytes;
    this.maxCaptureBytes = builder.maxCaptureBytes;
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
    CapturingResponse captured =
        CapturingResponse.wrapping(response, this::shouldPassThrough, maxCaptureBytes);
    chain.next(request, captured);
    if (captured.isPassThrough()) {
      return;
    }
    int bodyLen = captured.capturedBodyLength();
    String contentType = captured.firstHeader(HttpHeaderNames.CONTENT_TYPE);
    if (!isEligibleForCompression(captured, bodyLen, contentType)) {
      captured.flushTo(response);
      return;
    }
    appendVaryAcceptEncoding(captured);
    String encoding = negotiateEncoding(request);
    if (encoding == null) {
      captured.flushTo(response);
      return;
    }
    weakenStrongEtagIfPresent(captured);
    captured.removeHeader(HttpHeaderNames.CONTENT_LENGTH);
    captured.header(HttpHeaderNames.CONTENT_ENCODING, encoding);
    streamCompressed(captured, response, encoding);
  }

  private boolean shouldPassThrough(String headerName, String headerValue) {
    if (HttpHeaderNames.CONTENT_ENCODING.equalsIgnoreCase(headerName)) {
      return true;
    }
    return HttpHeaderNames.CONTENT_TYPE.equalsIgnoreCase(headerName)
        && !isCompressibleMimeType(headerValue);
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
      CapturingResponse captured, int bodyLength, @Nullable String contentType) {
    int status = captured.statusCode();
    if (status < 200 || status == 204 || status == 206 || status == 304) {
      return false;
    }
    if (bodyLength == 0 || bodyLength < minResponseBytes) {
      return false;
    }
    if (captured.hasHeader(HttpHeaderNames.CONTENT_ENCODING) || hasNoTransform(captured)) {
      return false;
    }
    return isCompressibleMimeType(contentType);
  }

  private static boolean hasNoTransform(CapturingResponse captured) {
    for (String value : captured.headers(HttpHeaderNames.CACHE_CONTROL)) {
      if (value.toLowerCase(Locale.ROOT).contains("no-transform")) {
        return true;
      }
    }
    return false;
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
      int len = header.length();
      int start = 0;
      while (start <= len) {
        int comma = header.indexOf(',', start);
        int end = comma < 0 ? len : comma;
        double q = resolveItemQuality(header, start, end);
        int nameEnd = resolveNameEnd(header, start, end);
        if (matchesTokenIgnoreCase(header, start, nameEnd, "gzip")) {
          gzipQ = Math.max(gzipQ, q);
        } else if (matchesTokenIgnoreCase(header, start, nameEnd, "deflate")) {
          deflateQ = Math.max(deflateQ, q);
        }
        if (comma < 0) {
          break;
        }
        start = comma + 1;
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

  private static int resolveNameEnd(String header, int start, int end) {
    int semi = header.indexOf(';', start);
    return (semi >= 0 && semi < end) ? semi : end;
  }

  private static double resolveItemQuality(String header, int start, int end) {
    int semi = header.indexOf(';', start);
    return (semi >= 0 && semi < end) ? parseQuality(header, semi + 1, end) : 1.0;
  }

  private static boolean matchesTokenIgnoreCase(String s, int start, int end, String target) {
    int left = trimLeft(s, start, end);
    int right = trimRight(s, left, end);
    return right - left == target.length()
        && s.regionMatches(true, left, target, 0, target.length());
  }

  private static double parseQuality(String header, int start, int end) {
    int pos = start;
    while (pos <= end) {
      int semi = header.indexOf(';', pos);
      int partEnd = (semi < 0 || semi >= end) ? end : semi;
      double q = parseQualityParam(header, pos, partEnd);
      if (q >= 0.0) {
        return q;
      }
      if (partEnd >= end) {
        break;
      }
      pos = partEnd + 1;
    }
    return 1.0;
  }

  private static double parseQualityParam(String header, int start, int end) {
    int left = trimLeft(header, start, end);
    int right = trimRight(header, left, end);
    if (right - left < 2 || header.charAt(left + 1) != '=') {
      return -1.0;
    }
    char qualityChar = header.charAt(left);
    if (qualityChar != 'q' && qualityChar != 'Q') {
      return -1.0;
    }
    try {
      double q = Double.parseDouble(header.substring(left + 2, right).trim());
      return (Double.isFinite(q) && q >= 0.0 && q <= 1.0) ? q : 0.0;
    } catch (NumberFormatException ignored) {
      return 0.0;
    }
  }

  private static int trimLeft(String s, int left, int right) {
    while (left < right && s.charAt(left) <= ' ') {
      left++;
    }
    return left;
  }

  private static int trimRight(String s, int left, int right) {
    while (right > left && s.charAt(right - 1) <= ' ') {
      right--;
    }
    return right;
  }

  private static void appendVaryAcceptEncoding(CapturingResponse captured) {
    List<String> existing = captured.headers(HttpHeaderNames.VARY);
    if (existing.isEmpty()) {
      captured.header(HttpHeaderNames.VARY, HttpHeaderNames.ACCEPT_ENCODING);
      return;
    }
    for (String value : existing) {
      String lower = value.toLowerCase(Locale.ROOT);
      if (lower.contains("*") || lower.contains("accept-encoding")) {
        return;
      }
    }
    String combined = String.join(", ", existing) + ", " + HttpHeaderNames.ACCEPT_ENCODING;
    captured.removeHeader(HttpHeaderNames.VARY);
    captured.header(HttpHeaderNames.VARY, combined);
  }

  private static void weakenStrongEtagIfPresent(CapturingResponse captured) {
    String existingEtag = captured.firstHeader(HttpHeaderNames.ETAG);
    if (existingEtag != null && existingEtag.startsWith("\"")) {
      captured.removeHeader(HttpHeaderNames.ETAG);
      captured.header(HttpHeaderNames.ETAG, "W/" + existingEtag);
    }
  }

  private static void streamCompressed(
      CapturingResponse captured, KestrelResponse target, String encoding) {
    captured.flushHeadersTo(target);
    byte[] raw = captured.rawBodyBuffer();
    int len = captured.capturedBodyLength();
    var compressed = new java.io.ByteArrayOutputStream(Math.max(256, len / 2));
    try (OutputStream compressor =
        "gzip".equals(encoding)
            ? new GZIPOutputStream(compressed)
            : new DeflaterOutputStream(compressed)) {
      compressor.write(raw, 0, len);
    } catch (IOException e) {
      throw MediaMappingException.serverWrite(
          "Failed to compress HTTP response with " + encoding, e);
    }
    target.send(compressed.toByteArray());
  }

  /** Fluent builder for {@link CompressionFilter}. */
  public static final class Builder {

    private int minResponseBytes = DEFAULT_MIN_BYTES;
    private int maxCaptureBytes = DEFAULT_MAX_CAPTURE_BYTES;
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
