package io.kestrel.cors;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

import io.kestrel.HttpMethod;
import io.kestrel.helidon.HelidonServerFeature;

import io.helidon.common.Weighted;
import io.helidon.webserver.WebServer;
import io.helidon.webserver.spi.ServerFeature;
import org.jspecify.annotations.Nullable;

/**
 * Configures Cross-Origin Resource Sharing (CORS) for Kestrel applications.
 *
 * <p>Instances are immutable and safe to share across virtual threads.
 */
public final class Cors implements HelidonServerFeature {

  private static final List<String> DEFAULT_METHODS =
      List.of("GET", "POST", "PUT", "DELETE", "PATCH", "HEAD", "OPTIONS");
  private static final List<String> DEFAULT_HEADERS = List.of("*");

  private final List<String> allowedOrigins;
  private final List<String> allowedMethods;
  private final List<String> allowedHeaders;
  private final List<String> exposedHeaders;
  private final boolean allowCredentials;
  private final @Nullable Duration maxAge;

  private Cors(
      List<String> allowedOrigins,
      List<String> allowedMethods,
      List<String> allowedHeaders,
      List<String> exposedHeaders,
      boolean allowCredentials,
      @Nullable Duration maxAge) {
    this.allowedOrigins = List.copyOf(allowedOrigins);
    this.allowedMethods = List.copyOf(allowedMethods);
    this.allowedHeaders = List.copyOf(allowedHeaders);
    this.exposedHeaders = List.copyOf(exposedHeaders);
    this.allowCredentials = allowCredentials;
    this.maxAge = maxAge;
  }

  /**
   * Creates a CORS configuration allowing the specified origins.
   *
   * @param origins One or more allowed origins (e.g., {@code "https://app.example.com"}) or {@code
   *     "*"}.
   * @return A new {@link Cors} configuration.
   */
  public static Cors allowOrigins(String... origins) {
    Objects.requireNonNull(origins, "origins must not be null");
    return allowOrigins(List.of(origins));
  }

  /**
   * Creates a CORS configuration allowing the specified origins.
   *
   * @param origins One or more allowed origins or {@code "*"}.
   * @return A new {@link Cors} configuration.
   */
  public static Cors allowOrigins(List<String> origins) {
    List<String> normalized = normalizeNonEmpty("origins", origins);
    return new Cors(normalized, DEFAULT_METHODS, DEFAULT_HEADERS, List.of(), false, null);
  }

  /**
   * Creates a permissive CORS configuration allowing all origins ({@code *}), standard HTTP
   * methods, and all request headers without credentials.
   *
   * @return A permissive {@link Cors} configuration.
   */
  public static Cors permissive() {
    return new Cors(List.of("*"), DEFAULT_METHODS, DEFAULT_HEADERS, List.of(), false, null);
  }

  /**
   * Configures the allowed HTTP methods for CORS requests.
   *
   * @param methods Allowed HTTP methods.
   * @return A new {@link Cors} instance with updated allowed methods.
   */
  public Cors allowMethods(HttpMethod... methods) {
    Objects.requireNonNull(methods, "methods must not be null");
    if (methods.length == 0) {
      throw new IllegalArgumentException("methods must not be empty");
    }
    List<String> names = new ArrayList<>(methods.length);
    for (HttpMethod method : methods) {
      Objects.requireNonNull(method, "methods must not contain null entries");
      names.add(method.name());
    }
    return new Cors(
        allowedOrigins, names, allowedHeaders, exposedHeaders, allowCredentials, maxAge);
  }

  /**
   * Configures the allowed HTTP methods for CORS requests.
   *
   * @param methods Allowed HTTP method names (e.g., {@code "GET"}, {@code "POST"}).
   * @return A new {@link Cors} instance with updated allowed methods.
   */
  public Cors allowMethods(String... methods) {
    Objects.requireNonNull(methods, "methods must not be null");
    List<String> normalized = normalizeNonEmpty("methods", List.of(methods));
    List<String> upper = new ArrayList<>(normalized.size());
    for (String method : normalized) {
      upper.add(method.toUpperCase(Locale.ROOT));
    }
    return new Cors(
        allowedOrigins, upper, allowedHeaders, exposedHeaders, allowCredentials, maxAge);
  }

  /**
   * Configures the allowed request headers for CORS preflight requests.
   *
   * @param headers Allowed header names or {@code "*"}.
   * @return A new {@link Cors} instance with updated allowed headers.
   */
  public Cors allowHeaders(String... headers) {
    Objects.requireNonNull(headers, "headers must not be null");
    List<String> normalized = normalizeNonEmpty("headers", List.of(headers));
    return new Cors(
        allowedOrigins, allowedMethods, normalized, exposedHeaders, allowCredentials, maxAge);
  }

  /**
   * Configures response headers exposed to browser clients via {@code
   * Access-Control-Expose-Headers}. Passing zero arguments clears exposed headers.
   *
   * @param headers Header names to expose.
   * @return A new {@link Cors} instance with updated exposed headers.
   */
  public Cors exposeHeaders(String... headers) {
    Objects.requireNonNull(headers, "headers must not be null");
    List<String> normalized = new ArrayList<>(headers.length);
    for (String header : headers) {
      if (header == null || header.isBlank()) {
        throw new IllegalArgumentException("exposedHeaders must not contain blank entries");
      }
      normalized.add(header.trim());
    }
    return new Cors(
        allowedOrigins, allowedMethods, allowedHeaders, normalized, allowCredentials, maxAge);
  }

  /**
   * Configures whether credentials (cookies, authorization headers) are allowed.
   *
   * @param allowCredentials {@code true} to allow credentials.
   * @return A new {@link Cors} instance with updated credentials setting.
   */
  public Cors allowCredentials(boolean allowCredentials) {
    if (allowCredentials && allowedOrigins.contains("*")) {
      throw new IllegalArgumentException(
          "allowCredentials(true) cannot be combined with wildcard '*' allowed origins");
    }
    return new Cors(
        allowedOrigins, allowedMethods, allowedHeaders, exposedHeaders, allowCredentials, maxAge);
  }

  /**
   * Configures how long preflight responses may be cached by browsers.
   *
   * @param maxAge Non-negative cache duration.
   * @return A new {@link Cors} instance with updated max-age.
   */
  public Cors maxAge(Duration maxAge) {
    Objects.requireNonNull(maxAge, "maxAge must not be null");
    if (maxAge.isNegative()) {
      throw new IllegalArgumentException("maxAge must not be negative: " + maxAge);
    }
    return new Cors(
        allowedOrigins, allowedMethods, allowedHeaders, exposedHeaders, allowCredentials, maxAge);
  }

  /** Returns the optional preflight cache duration. */
  public Optional<Duration> maxAge() {
    return Optional.ofNullable(maxAge);
  }

  /** Returns the immutable list of allowed origins. */
  public List<String> allowedOrigins() {
    return allowedOrigins;
  }

  /** Returns the immutable list of allowed HTTP methods. */
  public List<String> allowedMethods() {
    return allowedMethods;
  }

  /** Returns the immutable list of allowed request headers. */
  public List<String> allowedHeaders() {
    return allowedHeaders;
  }

  /** Returns the immutable list of exposed response headers. */
  public List<String> exposedHeaders() {
    return exposedHeaders;
  }

  /** Returns whether credentials are allowed. */
  public boolean credentialsAllowed() {
    return allowCredentials;
  }

  @Override
  public ServerFeature helidonFeature() {
    return new HelidonCorsServerFeature(this);
  }

  private static List<String> normalizeNonEmpty(String fieldName, List<String> values) {
    Objects.requireNonNull(values, fieldName + " must not be null");
    if (values.isEmpty()) {
      throw new IllegalArgumentException(fieldName + " must not be empty");
    }
    List<String> normalized = new ArrayList<>(values.size());
    for (String value : values) {
      if (value == null || value.isBlank()) {
        throw new IllegalArgumentException(fieldName + " must not contain blank entries");
      }
      normalized.add(value.trim());
    }
    return normalized;
  }

  private static final class HelidonCorsServerFeature implements ServerFeature, Weighted {

    private static final double CORS_WEIGHT = 1000.0;

    private final Cors cors;

    private HelidonCorsServerFeature(Cors cors) {
      this.cors = cors;
    }

    @Override
    public double weight() {
      return CORS_WEIGHT;
    }

    @Override
    public String name() {
      return "kestrel-cors";
    }

    @Override
    public String type() {
      return "kestrel-cors";
    }

    @Override
    public void setup(ServerFeatureContext context) {
      context.socket(WebServer.DEFAULT_SOCKET_NAME).httpRouting().addFilter(new CorsFilter(cors));
    }
  }
}
