package io.kestrel;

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
}
