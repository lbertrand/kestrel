package io.kestrel;

/** A functional interface representing a handler for a web request that requires configuration. */
@FunctionalInterface
public non-sealed interface ConfigRequestHandler extends RouteHandler {

  /**
   * Handles an incoming request.
   *
   * @param request The request object.
   * @param response The response object.
   * @param config The configuration object.
   */
  void handle(KestrelRequest request, KestrelResponse response, Config config);
}
