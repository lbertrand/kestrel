package io.kestrel;

import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;

/**
 * Service Provider Interface implemented by AOT-generated application bootstraps to construct a
 * configured {@link Kestrel} instance without runtime reflection.
 */
@FunctionalInterface
public interface KestrelApplication {

  /**
   * Creates the configured {@link Kestrel} server instance without starting it.
   *
   * @return The configured {@link Kestrel} instance.
   */
  Kestrel createApp();

  /**
   * Creates a configured {@link Kestrel} server instance for testing with optional controller
   * filtering and bean overrides. Production callers should use {@link #createApp()}.
   *
   * @param controllers Optional set of controller classes to load (empty or null loads all).
   * @param overrides Optional map of bean type to replacement instance.
   * @return The configured {@link Kestrel} instance.
   */
  default Kestrel createApp(
      @Nullable Set<Class<?>> controllers, @Nullable Map<Class<?>, Object> overrides) {
    return createApp();
  }
}
