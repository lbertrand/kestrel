package io.kestrel;

/** Functional interface for return-style route handlers returning an immutable {@link Response}. */
@FunctionalInterface
public non-sealed interface ResponseHandler extends RouteHandler {

  /**
   * Handles an incoming request and returns the outgoing {@link Response}.
   *
   * @param request The incoming Kestrel request.
   * @return The outgoing response.
   */
  Response<?> handle(KestrelRequest request);
}
