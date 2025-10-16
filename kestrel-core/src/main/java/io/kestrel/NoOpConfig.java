package io.kestrel;

import java.util.Optional;

/**
 * A default, no-op implementation of Config. This is used when no other implementation is found on
 * the classpath.
 */
public class NoOpConfig implements Config {

  @Override
  public Optional<String> getString(String key) {
    return Optional.empty();
  }

  @Override
  public Optional<Integer> getInt(String key) {
    return Optional.empty();
  }

  @Override
  public Optional<Long> getLong(String key) {
    return Optional.empty();
  }
}
