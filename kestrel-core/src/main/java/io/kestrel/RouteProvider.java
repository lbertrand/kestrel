package io.kestrel;

/**
 * A functional interface for providing routes to a router. This is used to modularize and group
 * route definitions.
 */
@FunctionalInterface
public interface RouteProvider {

  /**
   * Configures routes on the given router.
   *
   * @param router The router to configure.
   */
  void configure(Router router);

  /**
   * Configures routes on the given router with access to startup {@link Config}. By default
   * delegates to {@link #configure(Router)}.
   *
   * @param router The router to configure.
   * @param config The resolved startup configuration.
   */
  default void configure(Router router, Config config) {
    configure(router);
  }
}
