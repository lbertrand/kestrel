package io.kestrel;

import java.util.Optional;

/** A Service Provider Interface (SPI) for accessing configuration values. */
public interface Config {

  /**
   * Gets a configuration value as a String.
   *
   * @param key The configuration key.
   * @return An Optional containing the value, or empty if not found.
   */
  Optional<String> getString(String key);

  /**
   * Gets a configuration value as an Integer.
   *
   * @param key The configuration key.
   * @return An Optional containing the value, or empty if not found.
   */
  Optional<Integer> getInt(String key);

  /**
   * Gets a configuration value as a Long.
   *
   * @param key The configuration key.
   * @return An Optional containing the value, or empty if not found.
   */
  Optional<Long> getLong(String key);
}
