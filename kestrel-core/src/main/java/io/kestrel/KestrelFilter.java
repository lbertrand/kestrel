package io.kestrel;

import java.util.Objects;

/**
 * A functional interface representing a filter that can intercept and process web requests and
 * responses.
 */
@FunctionalInterface
public interface KestrelFilter {

  /**
   * Filters an incoming request and response.
   *
   * @param request The request object.
   * @param response The response object.
   * @param chain The filter chain to continue execution.
   */
  void filter(KestrelRequest request, KestrelResponse response, FilterChain chain);

  /**
   * Wraps a {@link KestrelFilter} so it only executes for requests matching {@code pathPrefix}.
   *
   * <p>Trailing {@code /*} and {@code /} are normalized, and matching honors segment boundaries
   * (for example, {@code /api} matches {@code /api} and {@code /api/items}, but not {@code
   * /apiv2}).
   *
   * @param pathPrefix The path prefix (for example {@code "/api"} or {@code "/api/*"}).
   * @param delegate The filter to invoke when the path matches.
   * @return A path-scoped {@link KestrelFilter}.
   */
  static KestrelFilter forPathPrefix(String pathPrefix, KestrelFilter delegate) {
    Objects.requireNonNull(pathPrefix, "pathPrefix must not be null");
    Objects.requireNonNull(delegate, "delegate must not be null");
    String normalized = normalizePrefix(pathPrefix);
    return (request, response, chain) -> {
      if (matchesPrefix(normalized, request.path())) {
        delegate.filter(request, response, chain);
      } else {
        chain.next();
      }
    };
  }

  private static String normalizePrefix(String rawPrefix) {
    String trimmed = rawPrefix.trim();
    if (trimmed.isEmpty()) {
      throw new IllegalArgumentException("pathPrefix must not be blank");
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

  private static boolean matchesPrefix(String normalizedPrefix, String requestPath) {
    if ("/".equals(normalizedPrefix)) {
      return true;
    }
    return requestPath.equals(normalizedPrefix) || requestPath.startsWith(normalizedPrefix + "/");
  }
}
