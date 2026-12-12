package io.kestrel.cors;

import java.util.HashSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import io.kestrel.http.HttpHeaderNames;

import io.helidon.http.HeaderName;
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

  private static final HeaderName ALLOW_ORIGIN_HEADER =
      HeaderNames.create(HttpHeaderNames.ACCESS_CONTROL_ALLOW_ORIGIN);
  private static final HeaderName ALLOW_METHODS_HEADER =
      HeaderNames.create(HttpHeaderNames.ACCESS_CONTROL_ALLOW_METHODS);
  private static final HeaderName ALLOW_HEADERS_HEADER =
      HeaderNames.create(HttpHeaderNames.ACCESS_CONTROL_ALLOW_HEADERS);
  private static final HeaderName ALLOW_CREDENTIALS_HEADER =
      HeaderNames.create(HttpHeaderNames.ACCESS_CONTROL_ALLOW_CREDENTIALS);
  private static final HeaderName EXPOSE_HEADERS_HEADER =
      HeaderNames.create(HttpHeaderNames.ACCESS_CONTROL_EXPOSE_HEADERS);
  private static final HeaderName MAX_AGE_HEADER =
      HeaderNames.create(HttpHeaderNames.ACCESS_CONTROL_MAX_AGE);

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
    boolean preflight = isPreflight(req);
    Optional<String> originOpt = req.headers().first(HeaderNames.ORIGIN);
    if (originOpt.isEmpty() || originOpt.get().isBlank()) {
      addVaryIfRestricted(res, preflight);
      chain.proceed();
      return;
    }

    String origin = originOpt.get();
    if (!isOriginAllowed(origin)) {
      addVaryIfRestricted(res, preflight);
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

  private void addVaryIfRestricted(RoutingResponse res, boolean preflight) {
    if (!allowAllOrigins) {
      res.headers().add(HeaderNames.VARY, preflight ? VARY_PREFLIGHT : HttpHeaderNames.ORIGIN);
    }
  }

  private static boolean isPreflight(RoutingRequest req) {
    return Method.OPTIONS.equals(req.prologue().method())
        && req.headers().first(HeaderNames.ACCESS_CONTROL_REQUEST_METHOD).isPresent();
  }

  private boolean isOriginAllowed(String origin) {
    return allowAllOrigins || allowedOrigins.contains(origin);
  }

  private void handlePreflight(RoutingRequest req, RoutingResponse res, String allowOriginValue) {
    res.headers().add(HeaderNames.VARY, VARY_PREFLIGHT);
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
    @Nullable String validatedRequestedHeaders = parseValidatedRequestHeaders(requestedHeadersOpt);
    if (requestedHeadersOpt.isPresent()
        && !requestedHeadersOpt.get().isBlank()
        && validatedRequestedHeaders == null) {
      res.status(Status.FORBIDDEN_403).send();
      return;
    }

    res.headers().set(ALLOW_ORIGIN_HEADER, allowOriginValue);
    res.headers().set(ALLOW_METHODS_HEADER, allowedMethodsHeader);
    String allowHeadersValue = resolveAllowHeadersValue(validatedRequestedHeaders);
    if (allowHeadersValue != null) {
      res.headers().set(ALLOW_HEADERS_HEADER, allowHeadersValue);
    }
    if (allowCredentials) {
      res.headers().set(ALLOW_CREDENTIALS_HEADER, "true");
    }
    if (maxAgeHeader != null) {
      res.headers().set(MAX_AGE_HEADER, maxAgeHeader);
    }
    res.status(Status.NO_CONTENT_204).send();
  }

  private @Nullable String parseValidatedRequestHeaders(Optional<String> requestedHeadersOpt) {
    if (requestedHeadersOpt.isEmpty() || requestedHeadersOpt.get().isBlank()) {
      return null;
    }
    String raw = requestedHeadersOpt.get();
    StringBuilder joined = new StringBuilder(raw.length());
    int start = 0;
    int len = raw.length();
    while (start <= len) {
      int comma = raw.indexOf(',', start);
      int end = comma < 0 ? len : comma;
      String token = raw.substring(start, end).trim();
      if (!isAllowedRequestHeaderToken(token)) {
        return null;
      }
      if (!joined.isEmpty()) {
        joined.append(", ");
      }
      joined.append(token);
      if (comma < 0) {
        break;
      }
      start = comma + 1;
    }
    return joined.isEmpty() ? null : joined.toString();
  }

  private boolean isAllowedRequestHeaderToken(String token) {
    return isValidHeaderToken(token)
        && (allowAllHeaders || allowedHeadersLower.contains(token.toLowerCase(Locale.ROOT)));
  }

  private static boolean isValidHeaderToken(String token) {
    if (token.isEmpty()) {
      return false;
    }
    for (int i = 0; i < token.length(); i++) {
      if (!isTchar(token.charAt(i))) {
        return false;
      }
    }
    return true;
  }

  private static boolean isTchar(char c) {
    if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')) {
      return true;
    }
    return "!#$%&'*+-.^_`|~".indexOf(c) >= 0;
  }

  private @Nullable String resolveAllowHeadersValue(@Nullable String validatedRequestedHeaders) {
    if (allowAllHeaders) {
      if (validatedRequestedHeaders != null) {
        return validatedRequestedHeaders;
      }
      return allowCredentials ? null : allowedHeadersHeader;
    }
    return allowedHeadersHeader;
  }

  private void applyActualHeaders(RoutingResponse res, String allowOriginValue) {
    res.headers().set(ALLOW_ORIGIN_HEADER, allowOriginValue);
    if (allowCredentials) {
      res.headers().set(ALLOW_CREDENTIALS_HEADER, "true");
    }
    if (exposedHeadersHeader != null) {
      res.headers().set(EXPOSE_HEADERS_HEADER, exposedHeadersHeader);
    }
    if (!allowAllOrigins) {
      res.headers().add(HeaderNames.VARY, HttpHeaderNames.ORIGIN);
    }
  }
}
