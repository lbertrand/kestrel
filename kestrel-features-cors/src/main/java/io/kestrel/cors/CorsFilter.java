package io.kestrel.cors;

import java.util.HashSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import io.kestrel.http.HttpHeaderNames;

import io.helidon.http.HeaderNames;
import io.helidon.http.Method;
import io.helidon.http.Status;
import io.helidon.webserver.http.Filter;
import io.helidon.webserver.http.FilterChain;
import io.helidon.webserver.http.RoutingRequest;
import io.helidon.webserver.http.RoutingResponse;
import org.jspecify.annotations.Nullable;

/** Package-private Helidon HTTP filter enforcing {@link Cors} rules with zero hot-path bloat. */
final class CorsFilter implements Filter {

  private static final String VARY_PREFLIGHT =
      HttpHeaderNames.ORIGIN
          + ", "
          + HttpHeaderNames.ACCESS_CONTROL_REQUEST_METHOD
          + ", "
          + HttpHeaderNames.ACCESS_CONTROL_REQUEST_HEADERS;

  private final boolean allowAllOrigins;
  private final Set<String> allowedOrigins;
  private final Set<String> allowedMethods;
  private final String allowedMethodsHeader;
  private final boolean allowAllHeaders;
  private final Set<String> allowedHeadersLower;
  private final String allowedHeadersHeader;
  private final @Nullable String exposedHeadersHeader;
  private final boolean allowCredentials;
  private final @Nullable String maxAgeHeader;

  CorsFilter(Cors cors) {
    this.allowAllOrigins = cors.allowedOrigins().contains("*");
    this.allowedOrigins = Set.copyOf(cors.allowedOrigins());
    this.allowedMethods = Set.copyOf(cors.allowedMethods());
    this.allowedMethodsHeader = String.join(", ", cors.allowedMethods());
    this.allowAllHeaders = cors.allowedHeaders().contains("*");
    Set<String> lower = new HashSet<>(cors.allowedHeaders().size());
    for (String header : cors.allowedHeaders()) {
      lower.add(header.toLowerCase(Locale.ROOT));
    }
    this.allowedHeadersLower = Set.copyOf(lower);
    this.allowedHeadersHeader = String.join(", ", cors.allowedHeaders());
    this.exposedHeadersHeader =
        cors.exposedHeaders().isEmpty() ? null : String.join(", ", cors.exposedHeaders());
    this.allowCredentials = cors.credentialsAllowed();
    this.maxAgeHeader =
        cors.maxAge().map(duration -> Long.toString(duration.toSeconds())).orElse(null);
  }

  @Override
  public void filter(FilterChain chain, RoutingRequest req, RoutingResponse res) {
    Optional<String> originOpt = req.headers().first(HeaderNames.ORIGIN);
    if (originOpt.isEmpty() || originOpt.get().isBlank()) {
      chain.proceed();
      return;
    }

    String origin = originOpt.get();
    boolean preflight = isPreflight(req);
    if (!isOriginAllowed(origin)) {
      if (preflight) {
        res.status(Status.FORBIDDEN_403).send();
      } else {
        chain.proceed();
      }
      return;
    }

    String allowOriginValue = allowAllOrigins ? "*" : origin;
    if (preflight) {
      handlePreflight(req, res, allowOriginValue);
      return;
    }
    applyActualHeaders(res, allowOriginValue);
    chain.proceed();
  }

  private static boolean isPreflight(RoutingRequest req) {
    return Method.OPTIONS.equals(req.prologue().method())
        && req.headers().first(HeaderNames.ACCESS_CONTROL_REQUEST_METHOD).isPresent();
  }

  private boolean isOriginAllowed(String origin) {
    return allowAllOrigins || allowedOrigins.contains(origin);
  }

  private void handlePreflight(RoutingRequest req, RoutingResponse res, String allowOriginValue) {
    String requestedMethod =
        req.headers()
            .first(HeaderNames.ACCESS_CONTROL_REQUEST_METHOD)
            .orElse("")
            .trim()
            .toUpperCase(Locale.ROOT);
    if (!allowedMethods.contains(requestedMethod)) {
      res.status(Status.FORBIDDEN_403).send();
      return;
    }

    Optional<String> requestedHeadersOpt =
        req.headers().first(HeaderNames.ACCESS_CONTROL_REQUEST_HEADERS);
    if (!areHeadersAllowed(requestedHeadersOpt)) {
      res.status(Status.FORBIDDEN_403).send();
      return;
    }

    res.header(HttpHeaderNames.ACCESS_CONTROL_ALLOW_ORIGIN, allowOriginValue);
    res.header(HttpHeaderNames.ACCESS_CONTROL_ALLOW_METHODS, allowedMethodsHeader);
    res.header(
        HttpHeaderNames.ACCESS_CONTROL_ALLOW_HEADERS,
        resolveAllowHeadersValue(requestedHeadersOpt));
    if (allowCredentials) {
      res.header(HttpHeaderNames.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true");
    }
    if (maxAgeHeader != null) {
      res.header(HttpHeaderNames.ACCESS_CONTROL_MAX_AGE, maxAgeHeader);
    }
    res.header(HttpHeaderNames.VARY, VARY_PREFLIGHT);
    res.status(Status.NO_CONTENT_204).send();
  }

  private boolean areHeadersAllowed(Optional<String> requestedHeadersOpt) {
    if (allowAllHeaders || requestedHeadersOpt.isEmpty() || requestedHeadersOpt.get().isBlank()) {
      return true;
    }
    String raw = requestedHeadersOpt.get();
    int start = 0;
    int len = raw.length();
    while (start <= len) {
      int comma = raw.indexOf(',', start);
      int end = comma < 0 ? len : comma;
      String token = raw.substring(start, end).trim();
      if (!token.isEmpty() && !allowedHeadersLower.contains(token.toLowerCase(Locale.ROOT))) {
        return false;
      }
      if (comma < 0) {
        break;
      }
      start = comma + 1;
    }
    return true;
  }

  private String resolveAllowHeadersValue(Optional<String> requestedHeadersOpt) {
    if (allowAllHeaders
        && requestedHeadersOpt.isPresent()
        && !requestedHeadersOpt.get().isBlank()) {
      return requestedHeadersOpt.get().trim();
    }
    return allowedHeadersHeader;
  }

  private void applyActualHeaders(RoutingResponse res, String allowOriginValue) {
    res.header(HttpHeaderNames.ACCESS_CONTROL_ALLOW_ORIGIN, allowOriginValue);
    if (allowCredentials) {
      res.header(HttpHeaderNames.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true");
    }
    if (exposedHeadersHeader != null) {
      res.header(HttpHeaderNames.ACCESS_CONTROL_EXPOSE_HEADERS, exposedHeadersHeader);
    }
    if (!allowAllOrigins) {
      res.header(HttpHeaderNames.VARY, HttpHeaderNames.ORIGIN);
    }
  }
}
