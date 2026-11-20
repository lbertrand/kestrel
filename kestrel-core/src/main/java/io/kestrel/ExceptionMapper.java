package io.kestrel;

/**
 * Maps unhandled {@link Throwable} instances thrown during request processing to HTTP responses.
 *
 * <p>Implementations return {@code true} if the exception was handled and a response was written,
 * or {@code false} to let another mapper or default server error handling take over.
 */
@FunctionalInterface
public interface ExceptionMapper {

  /**
   * Attempts to handle the given throwable.
   *
   * @param throwable The thrown exception or error.
   * @param request The current Kestrel request.
   * @param response The current Kestrel response.
   * @return {@code true} if handled; {@code false} otherwise.
   */
  boolean handle(Throwable throwable, KestrelRequest request, KestrelResponse response);
}
