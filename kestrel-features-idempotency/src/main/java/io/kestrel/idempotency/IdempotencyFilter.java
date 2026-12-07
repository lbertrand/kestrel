package io.kestrel.idempotency;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import io.kestrel.FilterChain;
import io.kestrel.KestrelFilter;
import io.kestrel.KestrelRequest;
import io.kestrel.KestrelResponse;
import io.kestrel.ProblemDetail;
import io.kestrel.RequestHandler;
import io.kestrel.exception.MediaMappingException;
import io.kestrel.exception.PayloadTooLargeException;
import io.kestrel.http.CapturingResponse;
import io.kestrel.http.RoutePathMatcher;

import org.jspecify.annotations.Nullable;

/**
 * {@link KestrelFilter} implementing {@code Idempotency-Key} deduplication, in-flight conflict
 * detection ({@code 409 Conflict}), SHA-256 request payload fingerprinting ({@code 422
 * Unprocessable Content}), and response replay ({@code Idempotency-Replayed: true}).
 */
public final class IdempotencyFilter implements KestrelFilter {

  /** Default request header carrying the client idempotency key. */
  public static final String DEFAULT_HEADER = "Idempotency-Key";

  /** Response header added with value {@code "true"} when a cached response is replayed. */
  public static final String HEADER_REPLAYED = "Idempotency-Replayed";

  private static final System.Logger LOGGER = System.getLogger(IdempotencyFilter.class.getName());
  private static final int MAX_KEY_LENGTH = 255;
  private static final Set<String> SAFE_OR_IDEMPOTENT_METHODS =
      Set.of("GET", "HEAD", "OPTIONS", "DELETE");
  private static final Set<String> STRIPPED_HEADERS_LOWER =
      Set.of(
          "set-cookie",
          "www-authenticate",
          "proxy-authenticate",
          "authorization",
          "connection",
          "keep-alive",
          "transfer-encoding",
          "date",
          "x-trace-id");

  private final IdempotencyStore store;
  private final String headerName;
  private final Duration ttl;
  private final boolean required;
  private final int maxBodyBytes;
  private final int maxResponseBodyBytes;
  private final @Nullable String routeMethod;
  private final @Nullable List<String> routeSegments;
  private final @Nullable Function<KestrelRequest, @Nullable String> keyScopeExtractor;

  private IdempotencyFilter(Builder builder) {
    this.store = builder.store;
    this.headerName = builder.headerName;
    this.ttl = builder.ttl;
    this.required = builder.required;
    this.maxBodyBytes = builder.maxBodyBytes;
    this.maxResponseBodyBytes = builder.maxResponseBodyBytes;
    this.routeMethod = builder.routeMethod;
    this.routeSegments = builder.routeSegments;
    this.keyScopeExtractor = builder.keyScopeExtractor;
  }

  /**
   * Creates a new {@link IdempotencyFilter} builder backed by {@code store}.
   *
   * @param store Backing {@link IdempotencyStore}.
   * @return A new builder.
   */
  public static Builder builder(IdempotencyStore store) {
    return new Builder(store);
  }

  @Override
  public void filter(KestrelRequest request, KestrelResponse response, FilterChain chain) {
    if (!shouldProcess(request)) {
      chain.next();
      return;
    }
    String keyScope = keyScopeExtractor != null ? keyScopeExtractor.apply(request) : null;
    processIdempotent(request, response, keyScope, chain::next, chain::next);
  }

  /**
   * Executes {@code handler} with {@code Idempotency-Key} deduplication, optionally scoped by
   * {@code keyScope} (e.g., authenticated subject).
   *
   * @param request Incoming HTTP request.
   * @param response HTTP response.
   * @param handler Route handler to execute on a new idempotency key.
   */
  public void execute(KestrelRequest request, KestrelResponse response, RequestHandler handler) {
    execute(request, response, null, handler);
  }

  /**
   * Executes {@code handler} with {@code Idempotency-Key} deduplication, scoped by {@code keyScope}
   * when non-null and non-empty.
   *
   * @param request Incoming HTTP request.
   * @param response HTTP response.
   * @param keyScope Optional isolation scope (e.g., {@code Principal::subject}), or {@code null}.
   * @param handler Route handler to execute on a new idempotency key.
   */
  public void execute(
      KestrelRequest request,
      KestrelResponse response,
      @Nullable String keyScope,
      RequestHandler handler) {
    Objects.requireNonNull(request, "request must not be null");
    Objects.requireNonNull(response, "response must not be null");
    Objects.requireNonNull(handler, "handler must not be null");
    processIdempotent(
        request, response, keyScope, handler, () -> handler.handle(request, response));
  }

  private void processIdempotent(
      KestrelRequest request,
      KestrelResponse response,
      @Nullable String keyScope,
      RequestHandler action,
      Runnable passthrough) {
    Optional<String> keyOpt =
        request.header(headerName).map(String::trim).filter(v -> !v.isEmpty());
    if (keyOpt.isEmpty()) {
      if (required) {
        response.problem(
            ProblemDetail.of(400, "Bad Request", "Missing required header: " + headerName));
      } else {
        passthrough.run();
      }
      return;
    }

    String rawKey = keyOpt.get();
    if (!isValidIdempotencyKey(rawKey)) {
      response.problem(ProblemDetail.of(400, "Bad Request", "Invalid " + headerName + " header"));
      return;
    }
    String key = scopeKey(keyScope, rawKey);
    byte[] bodyBytes = readBoundedBody(request.inputStream(), maxBodyBytes);
    String requestHash = fingerprint(request.method(), request.uri(), bodyBytes);
    switch (store.claim(key, requestHash, ttl)) {
      case ClaimResult.Acquired ignored ->
          executeAndStore(key, requestHash, request, bodyBytes, response, action);
      case ClaimResult.Replay replay -> writeReplay(response, replay.record());
      case ClaimResult.InProgress ignored ->
          response.problem(
              ProblemDetail.of(
                  409, "Conflict", "Request with this Idempotency-Key is already in progress"));
      case ClaimResult.HashMismatch ignored ->
          response.problem(
              ProblemDetail.unprocessableEntity(
                  "Idempotency-Key was already used with a different request payload"));
    }
  }

  private boolean shouldProcess(KestrelRequest request) {
    if (routeMethod != null && routeSegments != null) {
      return routeMethod.equalsIgnoreCase(request.method())
          && RoutePathMatcher.matchesSegments(routeSegments, request.path());
    }
    return !SAFE_OR_IDEMPOTENT_METHODS.contains(
        request.method().toUpperCase(java.util.Locale.ROOT));
  }

  private void executeAndStore(
      String key,
      String requestHash,
      KestrelRequest request,
      byte[] bodyBytes,
      KestrelResponse response,
      RequestHandler action) {
    BufferedKestrelRequest bufferedReq = new BufferedKestrelRequest(request, bodyBytes);
    CapturingResponse capturingRes = CapturingResponse.buffering(maxResponseBodyBytes);
    try {
      action.handle(bufferedReq, capturingRes);
    } catch (Throwable failure) {
      abandonSafely(key, requestHash, failure);
      throw failure;
    }
    int status = capturingRes.statusCode();
    if (status == 429 || status >= 500) {
      abandonSafely(key, requestHash, null);
      capturingRes.flushTo(response);
      return;
    }
    try {
      store.complete(
          key,
          requestHash,
          status,
          sanitizeHeaders(capturingRes.capturedHeaders()),
          capturingRes.capturedBody(),
          ttl);
    } catch (RuntimeException completeFailure) {
      LOGGER.log(
          System.Logger.Level.WARNING,
          "Failed to persist completed idempotency record after handler execution; returning live response",
          completeFailure);
    }
    capturingRes.flushTo(response);
  }

  private void abandonSafely(
      String key, String requestHash, @org.jspecify.annotations.Nullable Throwable primaryFailure) {
    try {
      store.abandon(key, requestHash);
    } catch (Throwable abandonFailure) {
      if (primaryFailure != null) {
        primaryFailure.addSuppressed(abandonFailure);
      }
    }
  }

  private static void writeReplay(KestrelResponse response, IdempotencyRecord record) {
    response.status(record.status());
    sanitizeHeaders(record.headers()).forEach(response::header);
    response.header(HEADER_REPLAYED, "true");
    byte[] body = record.body();
    if (body.length == 0) {
      response.send();
      return;
    }
    try (OutputStream out = response.outputStream()) {
      out.write(body);
    } catch (IOException e) {
      throw MediaMappingException.serverWrite("Failed to write replayed response", e);
    }
  }

  private static boolean isValidIdempotencyKey(String key) {
    int len = key.length();
    if (len == 0 || len > MAX_KEY_LENGTH) {
      return false;
    }
    for (int i = 0; i < len; i++) {
      char c = key.charAt(i);
      if (c < 0x21 || c > 0x7E) {
        return false;
      }
    }
    return true;
  }

  private static String scopeKey(@Nullable String keyScope, String rawKey) {
    if (keyScope == null || keyScope.isEmpty()) {
      return rawKey;
    }
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      digest.update(keyScope.getBytes(StandardCharsets.UTF_8));
      digest.update((byte) '\n');
      digest.update(rawKey.getBytes(StandardCharsets.UTF_8));
      return "s:" + HexFormat.of().formatHex(digest.digest());
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 algorithm unavailable", e);
    }
  }

  private static Map<String, String> sanitizeHeaders(Map<String, String> headers) {
    if (headers.isEmpty()) {
      return Map.of();
    }
    Map<String, String> filtered = new LinkedHashMap<>();
    for (Map.Entry<String, String> entry : headers.entrySet()) {
      String lower = entry.getKey().toLowerCase(Locale.ROOT);
      if (!STRIPPED_HEADERS_LOWER.contains(lower) && !lower.startsWith("x-ratelimit-")) {
        filtered.put(entry.getKey(), entry.getValue());
      }
    }
    return Map.copyOf(filtered);
  }

  private static byte[] readBoundedBody(InputStream in, int maxBytes) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] chunk = new byte[4096];
    int total = 0;
    try {
      int read;
      while ((read = in.read(chunk)) != -1) {
        total += read;
        if (total > maxBytes) {
          throw new PayloadTooLargeException(
              "Request body exceeds idempotency maxBodyBytes limit of " + maxBytes);
        }
        out.write(chunk, 0, read);
      }
      return out.toByteArray();
    } catch (IOException e) {
      throw new MediaMappingException("Failed to read request body", e);
    }
  }

  private static String fingerprint(String method, String path, byte[] bodyBytes) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      digest.update(method.getBytes(StandardCharsets.UTF_8));
      digest.update((byte) '\n');
      digest.update(path.getBytes(StandardCharsets.UTF_8));
      digest.update((byte) '\n');
      digest.update(bodyBytes);
      return HexFormat.of().formatHex(digest.digest());
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 algorithm unavailable", e);
    }
  }

  /** Fluent builder for {@link IdempotencyFilter}. */
  public static final class Builder {

    private final IdempotencyStore store;
    private String headerName = DEFAULT_HEADER;
    private Duration ttl = Duration.ofHours(24);
    private boolean required;
    private int maxBodyBytes = 1_048_576;
    private int maxResponseBodyBytes = 1_048_576;
    private @Nullable String routeMethod;
    private @Nullable List<String> routeSegments;
    private @Nullable Function<KestrelRequest, @Nullable String> keyScopeExtractor;

    private Builder(IdempotencyStore store) {
      this.store = Objects.requireNonNull(store, "store must not be null");
    }

    /**
     * Sets the request header name carrying the idempotency key (default {@code Idempotency-Key}).
     */
    public Builder headerName(String headerName) {
      if (headerName == null || headerName.isBlank()) {
        throw new IllegalArgumentException("headerName must not be null or blank");
      }
      this.headerName = headerName.trim();
      return this;
    }

    /** Sets the idempotency key time-to-live (default {@code 24 hours}). */
    public Builder ttl(Duration ttl) {
      Objects.requireNonNull(ttl, "ttl must not be null");
      if (ttl.isZero() || ttl.isNegative() || ttl.toMillis() < 1L) {
        throw new IllegalArgumentException("ttl must be >= 1ms");
      }
      this.ttl = ttl;
      return this;
    }

    /** Sets whether requests without the idempotency header are rejected with HTTP {@code 400}. */
    public Builder required(boolean required) {
      this.required = required;
      return this;
    }

    /** Sets the maximum request body size in bytes buffered for fingerprinting (default 1 MiB). */
    public Builder maxBodyBytes(int maxBodyBytes) {
      if (maxBodyBytes < 1) {
        throw new IllegalArgumentException("maxBodyBytes must be >= 1");
      }
      this.maxBodyBytes = maxBodyBytes;
      return this;
    }

    /** Sets the maximum response body size in bytes buffered for replay storage (default 1 MiB). */
    public Builder maxResponseBodyBytes(int maxResponseBodyBytes) {
      if (maxResponseBodyBytes < 1) {
        throw new IllegalArgumentException("maxResponseBodyBytes must be >= 1");
      }
      this.maxResponseBodyBytes = maxResponseBodyBytes;
      return this;
    }

    /**
     * Configures an optional scope extractor (e.g., tenant or authenticated principal) used by
     * {@link #filter(KestrelRequest, KestrelResponse, FilterChain)} to isolate idempotency keys.
     */
    public Builder keyScopeExtractor(Function<KestrelRequest, @Nullable String> keyScopeExtractor) {
      this.keyScopeExtractor =
          Objects.requireNonNull(keyScopeExtractor, "keyScopeExtractor must not be null");
      return this;
    }

    /**
     * Scopes this filter to a specific HTTP method and path template (supporting {@code {param}}
     * path segments).
     *
     * @param method HTTP method (e.g., {@code "POST"}).
     * @param pathTemplate Route path template (e.g., {@code "/orders/{id}/pay"}).
     * @return This builder.
     */
    public Builder forRoute(String method, String pathTemplate) {
      if (method == null || method.isBlank()) {
        throw new IllegalArgumentException("method must not be null or blank");
      }
      if (pathTemplate == null || pathTemplate.isBlank()) {
        throw new IllegalArgumentException("pathTemplate must not be null or blank");
      }
      this.routeMethod = method.trim().toUpperCase(java.util.Locale.ROOT);
      this.routeSegments = RoutePathMatcher.splitSegments(pathTemplate);
      return this;
    }

    /** Builds the configured {@link IdempotencyFilter}. */
    public IdempotencyFilter build() {
      return new IdempotencyFilter(this);
    }
  }
}
