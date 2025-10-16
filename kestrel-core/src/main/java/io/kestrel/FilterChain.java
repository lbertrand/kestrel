package io.kestrel;

/**
 * A functional interface representing the filter chain. It allows filters to continue the execution
 * of the request to the next filter or the final handler.
 */
public interface FilterChain {

  /** Continues the execution of the filter chain. */
  void next();
}
