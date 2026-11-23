package io.kestrel.exception;

/**
 * A runtime exception thrown when there is an error during media serialization or deserialization.
 * This exception wraps the underlying cause of the error.
 */
public class MediaMappingException extends RuntimeException {

  /**
   * Creates a {@link MediaMappingException} with a detail message.
   *
   * @param message Detail message.
   */
  public MediaMappingException(String message) {
    super(message);
  }

  public MediaMappingException(String message, Throwable cause) {
    super(message, cause);
  }
}
