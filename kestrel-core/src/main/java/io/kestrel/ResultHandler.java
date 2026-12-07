package io.kestrel;

import org.jspecify.annotations.Nullable;

/**
 * Functional interface for return-style route handlers that produce a typed result serialized with
 * an explicit {@link io.kestrel.media.MediaWriter}.
 *
 * @param <T> The result type returned by the handler.
 */
@FunctionalInterface
public interface ResultHandler<T> {

  /**
   * Handles an incoming request and returns the typed result (or {@code null} for 404 Not Found).
   *
   * @param request The incoming Kestrel request.
   * @return The result value, or {@code null}.
   */
  @Nullable T handle(KestrelRequest request);
}
