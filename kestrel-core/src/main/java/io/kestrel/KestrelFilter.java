package io.kestrel;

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
}
