package io.kestrel.httpclient;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

import io.kestrel.HttpMethod;
import io.kestrel.MimeTypes;
import io.kestrel.ProblemDetail;
import io.kestrel.TraceContext;
import io.kestrel.concurrency.Bulkhead;
import io.kestrel.http.HttpHeaderNames;
import io.kestrel.media.MediaReader;
import io.kestrel.media.MediaWriter;

import org.jspecify.annotations.Nullable;

/** Fluent outbound HTTP request builder backed by {@link KestrelHttpClient}. */
public final class HttpClientRequest {

  private final HttpClient jdkClient;
  private final HttpClientConfig config;
  private final HttpMethod method;
  private final String pathOrUrl;
  private final Map<String, String> pathParams = new LinkedHashMap<>();
  private final Map<String, List<String>> queryParams = new LinkedHashMap<>();
  private final Map<String, String> headersByLowerName = new LinkedHashMap<>();
  private final Map<String, String> canonicalHeaderNames = new LinkedHashMap<>();
  private HttpRequest.BodyPublisher bodyPublisher = HttpRequest.BodyPublishers.noBody();
  private @Nullable String contentType;
  private Duration timeout;
  private @Nullable RetryPolicy retryPolicy;
  private @Nullable Bulkhead bulkhead;

  HttpClientRequest(
      HttpClient jdkClient, HttpClientConfig config, HttpMethod method, String pathOrUrl) {
    this.jdkClient = jdkClient;
    this.config = config;
    this.method = method;
    this.pathOrUrl = Objects.requireNonNull(pathOrUrl, "pathOrUrl must not be null");
    this.timeout = config.requestTimeout();
    this.retryPolicy = config.retryPolicy();
    this.bulkhead = config.bulkhead();
    config.defaultHeaders().forEach(this::putHeaderIgnoreCase);
  }

  /** Substitutes a {@code {name}} path placeholder with an URL-encoded value. */
  public HttpClientRequest pathParam(String name, Object value) {
    Objects.requireNonNull(name, "name must not be null");
    Objects.requireNonNull(value, "value must not be null");
    String raw = String.valueOf(value);
    if (".".equals(raw) || "..".equals(raw) || raw.indexOf('/') >= 0 || raw.indexOf('\\') >= 0) {
      throw new IllegalArgumentException("Invalid pathParam segment: " + raw);
    }
    this.pathParams.put(name, encodePathSegment(raw));
    return this;
  }

  /** Appends a query parameter; {@code null} values are ignored. */
  public HttpClientRequest queryParam(String name, @Nullable Object value) {
    Objects.requireNonNull(name, "name must not be null");
    if (value != null) {
      this.queryParams.computeIfAbsent(name, k -> new ArrayList<>()).add(String.valueOf(value));
    }
    return this;
  }

  /** Sets a request header (case-insensitive); {@code null} values are ignored. */
  public HttpClientRequest header(String name, @Nullable String value) {
    Objects.requireNonNull(name, "name must not be null");
    if (value != null) {
      putHeaderIgnoreCase(name, value);
    }
    return this;
  }

  private void putHeaderIgnoreCase(String name, String value) {
    String lower = name.toLowerCase(Locale.ROOT);
    canonicalHeaderNames.putIfAbsent(lower, name);
    headersByLowerName.put(lower, value);
  }

  /** Sets the {@code Content-Type} header for this request. */
  public HttpClientRequest contentType(String contentType) {
    this.contentType = Objects.requireNonNull(contentType, "contentType must not be null");
    return this;
  }

  /** Overrides the per-request timeout. */
  public HttpClientRequest timeout(Duration timeout) {
    Objects.requireNonNull(timeout, "timeout must not be null");
    if (timeout.isZero() || timeout.isNegative()) {
      throw new IllegalArgumentException("timeout must be positive");
    }
    this.timeout = timeout;
    return this;
  }

  /** Overrides the per-request {@link RetryPolicy}. */
  public HttpClientRequest retryPolicy(RetryPolicy retryPolicy) {
    this.retryPolicy = Objects.requireNonNull(retryPolicy, "retryPolicy must not be null");
    return this;
  }

  /** Overrides the per-request {@link Bulkhead}. */
  public HttpClientRequest bulkhead(Bulkhead bulkhead) {
    this.bulkhead = Objects.requireNonNull(bulkhead, "bulkhead must not be null");
    return this;
  }

  /** Sets a raw UTF-8 string request body. */
  public HttpClientRequest body(String body) {
    Objects.requireNonNull(body, "body must not be null");
    this.bodyPublisher = HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8);
    if (this.contentType == null) {
      this.contentType = MimeTypes.TEXT_PLAIN;
    }
    return this;
  }

  /** Serializes {@code value} with a zero-reflection {@link MediaWriter}. */
  public <T> HttpClientRequest body(T value, MediaWriter<T> writer) {
    Objects.requireNonNull(writer, "writer must not be null");
    var out = new ByteArrayOutputStream();
    writer.write(value, out);
    this.bodyPublisher = HttpRequest.BodyPublishers.ofByteArray(out.toByteArray());
    String writerContentType = writer.contentType();
    if (writerContentType != null && !writerContentType.isBlank()) {
      this.contentType = writerContentType;
    }
    return this;
  }

  /** Executes the request and returns the raw string {@link HttpClientResponse}. */
  public HttpClientResponse<String> exchange() {
    HttpResponse<byte[]> raw = executeRaw();
    byte[] bytes = raw.body();
    String text = bytes.length == 0 ? "" : new String(bytes, StandardCharsets.UTF_8);
    Optional<ProblemDetail> problem = parseProblemIfPresent(raw, bytes);
    return new HttpClientResponse<>(
        raw.statusCode(), raw.headers().map(), text, problem.orElse(null));
  }

  /** Executes the request and deserializes 2xx bodies using {@code reader}. */
  public <T> HttpClientResponse<T> exchange(MediaReader<T> reader) {
    Objects.requireNonNull(reader, "reader must not be null");
    HttpResponse<byte[]> raw = executeRaw();
    byte[] bytes = raw.body();
    Optional<ProblemDetail> problem = parseProblemIfPresent(raw, bytes);
    T decoded = null;
    if (is2xx(raw.statusCode()) && bytes.length > 0) {
      decoded = reader.read(new ByteArrayInputStream(bytes));
    }
    return new HttpClientResponse<>(
        raw.statusCode(), raw.headers().map(), decoded, problem.orElse(null));
  }

  /** Executes the request, throwing {@link HttpClientException} on non-2xx responses. */
  public void send() {
    HttpClientResponse<String> response = exchange();
    if (!response.isSuccessful()) {
      throw toStatusException(response);
    }
  }

  /** Executes the request and returns the deserialized body, throwing on non-2xx. */
  public <T> T send(MediaReader<T> reader) {
    HttpClientResponse<T> response = exchange(reader);
    if (!response.isSuccessful()) {
      throw toStatusException(response);
    }
    T body = response.body();
    if (body == null) {
      throw new HttpClientException(response.status(), null, response.problemDetail().orElse(null));
    }
    return body;
  }

  /** Executes the request and returns the response string, throwing on non-2xx. */
  public String sendString() {
    HttpClientResponse<String> response = exchange();
    if (!response.isSuccessful()) {
      throw toStatusException(response);
    }
    return Objects.requireNonNullElse(response.body(), "");
  }

  /**
   * Executes the request, returning {@link Optional#empty()} on 404 and throwing on other errors.
   */
  public Optional<String> sendOptionalString() {
    HttpClientResponse<String> response = exchange();
    if (response.status() == 404) {
      return Optional.empty();
    }
    if (!response.isSuccessful()) {
      throw toStatusException(response);
    }
    return Optional.ofNullable(response.body());
  }

  /**
   * Executes the request, returning {@link Optional#empty()} on 404 or empty 2xx body, and throwing
   * on other non-2xx errors.
   */
  public <T> Optional<T> sendOptional(MediaReader<T> reader) {
    HttpClientResponse<T> response = exchange(reader);
    if (response.status() == 404) {
      return Optional.empty();
    }
    if (!response.isSuccessful()) {
      throw toStatusException(response);
    }
    return Optional.ofNullable(response.body());
  }

  private HttpResponse<byte[]> executeRaw() {
    HttpRequest.Builder builder =
        HttpRequest.newBuilder()
            .uri(buildUri())
            .timeout(timeout)
            .method(method.name(), bodyPublisher);
    applyHeaders(builder);
    return ResilientHttpExecutor.execute(
        jdkClient, builder.build(), method, retryPolicy, bulkhead, config);
  }

  private void applyHeaders(HttpRequest.Builder builder) {
    if (contentType != null && !hasHeaderIgnoreCase(HttpHeaderNames.CONTENT_TYPE)) {
      builder.header(HttpHeaderNames.CONTENT_TYPE, contentType);
    }
    headersByLowerName.forEach(
        (lower, value) -> builder.header(canonicalHeaderNames.getOrDefault(lower, lower), value));
    if (config.propagateTraceContext()) {
      TraceContext.injectIfPresent(this::hasHeaderIgnoreCase, builder::header);
    }
  }

  private boolean hasHeaderIgnoreCase(String target) {
    return headersByLowerName.containsKey(target.toLowerCase(Locale.ROOT));
  }

  private URI buildUri() {
    String resolved = resolvePathParams(pathOrUrl);
    String full = prependBaseUrl(resolved);
    if (queryParams.isEmpty()) {
      return URI.create(full);
    }
    String query =
        queryParams.entrySet().stream()
            .flatMap(e -> e.getValue().stream().map(v -> encode(e.getKey()) + "=" + encode(v)))
            .collect(Collectors.joining("&"));
    String separator = full.contains("?") ? "&" : "?";
    return URI.create(full + separator + query);
  }

  private String resolvePathParams(String template) {
    String result = template;
    for (Map.Entry<String, String> entry : pathParams.entrySet()) {
      result = result.replace("{" + entry.getKey() + "}", entry.getValue());
    }
    return result;
  }

  private String prependBaseUrl(String target) {
    String base = config.baseUrl();
    if (target.startsWith("http://") || target.startsWith("https://")) {
      if (base != null) {
        throw new IllegalArgumentException(
            "Absolute URL cannot override configured baseUrl: " + target);
      }
      return target;
    }
    if (base == null) {
      throw new IllegalStateException("Relative path requires baseUrl: " + target);
    }
    return target.startsWith("/") ? base + target : base + "/" + target;
  }

  private static Optional<ProblemDetail> parseProblemIfPresent(
      HttpResponse<byte[]> raw, byte[] bytes) {
    if (is2xx(raw.statusCode()) || bytes.length == 0) {
      return Optional.empty();
    }
    Optional<String> ct = raw.headers().firstValue(HttpHeaderNames.CONTENT_TYPE);
    if (ct.isEmpty() || !ct.get().contains(MimeTypes.APPLICATION_PROBLEM_JSON)) {
      return Optional.empty();
    }
    try {
      return Optional.of(ProblemDetail.codec().read(new ByteArrayInputStream(bytes)));
    } catch (RuntimeException ignored) {
      return Optional.empty();
    }
  }

  private static HttpClientException toStatusException(HttpClientResponse<?> response) {
    String rawBody = response.body() instanceof String text ? text : null;
    return new HttpClientException(
        response.status(), rawBody, response.problemDetail().orElse(null));
  }

  private static boolean is2xx(int status) {
    return status >= 200 && status < 300;
  }

  private static String encodePathSegment(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
  }

  private static String encode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
  }
}
