package io.kestrel.exception;

/** Unchecked exception thrown when configuration loading, binding, or conversion fails. */
public class ConfigException extends RuntimeException {

  /**
   * Creates a new {@link ConfigException} with the given message.
   *
   * @param message Description of the configuration failure.
   */
  public ConfigException(String message) {
    super(message);
  }

  /**
   * Creates a new {@link ConfigException} with the given message and underlying cause.
   *
   * @param message Description of the configuration failure.
   * @param cause The underlying failure cause.
   */
  public ConfigException(String message, Throwable cause) {
    super(message, cause);
  }
}
