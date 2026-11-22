package io.kestrel;

/**
 * A functional interface for configuring routes using startup {@link Config}, allowing typed
 * configuration records to be bound once at server startup without per-request lookups.
 */
@FunctionalInterface
public interface ConfigRouteProvider {

  /**
   * Configures routes on the given router with access to startup {@link Config}.
   *
   * @param router The router to configure.
   * @param config The resolved startup configuration.
   */
  void configure(Router router, Config config);
}
