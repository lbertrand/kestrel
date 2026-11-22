package io.kestrel;

/**
 * Functional mapper for binding typed configuration objects from a {@link Config} source without
 * runtime reflection.
 *
 * @param <T> The bound configuration type.
 */
@FunctionalInterface
public interface ConfigReader<T> {

  /**
   * Reads a typed configuration value or record under the given key prefix.
   *
   * @param config The configuration source.
   * @param prefix The configuration key prefix (e.g., {@code "app.db"}).
   * @return The bound configuration instance.
   */
  T read(Config config, String prefix);
}
