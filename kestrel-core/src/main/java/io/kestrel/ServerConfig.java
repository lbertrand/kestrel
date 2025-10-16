package io.kestrel;

/**
 * A configuration facade for server-level features, providing a safe way to interact with the
 * underlying web server builder without exposing its specific implementation (e.g., Helidon's
 * WebServer.Builder).
 */
public interface ServerConfig {

  /**
   * Adds a feature to the underlying server. The feature must be a valid feature object for the
   * underlying server implementation (e.g., a Helidon ServerFeature).
   *
   * @param feature The feature to add.
   * @return This ServerConfig instance for fluent chaining.
   */
  ServerConfig addFeature(Object feature);
}
