package io.kestrel;

/** A functional interface representing a handler for a web request. */
@FunctionalInterface
public non-sealed interface RequestHandler extends RouteHandler {

  /**
   * Handles an incoming request.
   *
   * @param request The request object.
   * @param response The response object.
   */
  void handle(KestrelRequest request, KestrelResponse response);
}
