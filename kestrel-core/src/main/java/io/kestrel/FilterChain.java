package io.kestrel;

/**
 * A functional interface representing the filter chain. It allows filters to continue the execution
 * of the request to the next filter or the final handler.
 */
public interface FilterChain {

  /** Continues the execution of the filter chain. */
  void next();

  /**
   * Continues execution of the filter chain with wrapped {@code request} and {@code response}
   * instances (for example, body-buffering or response-capturing decorators).
   *
   * @param request Request passed to downstream filters and handler.
   * @param response Response passed to downstream filters and handler.
   */
  default void next(KestrelRequest request, KestrelResponse response) {
    next();
  }
}
