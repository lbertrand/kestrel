package io.kestrel;

/**
 * Functional interface for handling a specific exception type thrown during request processing.
 *
 * @param <E> The exception type handled by this handler.
 */
@FunctionalInterface
public interface ExceptionHandler<E extends Throwable> {

  /**
   * Handles the given exception and writes an appropriate response.
   *
   * @param exception The exception that was thrown.
   * @param request The current Kestrel request.
   * @param response The current Kestrel response.
   */
  void handle(E exception, KestrelRequest request, KestrelResponse response);
}
