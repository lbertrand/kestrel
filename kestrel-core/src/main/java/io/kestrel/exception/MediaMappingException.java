package io.kestrel.exception;

/**
 * A runtime exception thrown when there is an error during media serialization or deserialization.
 * This exception wraps the underlying cause of the error.
 */
public class MediaMappingException extends RuntimeException {

  private final boolean clientError;

  /**
   * Creates a client-facing {@link MediaMappingException} with a detail message.
   *
   * @param message Detail message.
   */
  public MediaMappingException(String message) {
    super(message);
    this.clientError = true;
  }

  /**
   * Creates a client-facing {@link MediaMappingException} with a detail message and cause.
   *
   * @param message Detail message.
   * @param cause Underlying cause.
   */
  public MediaMappingException(String message, Throwable cause) {
    super(message, cause);
    this.clientError = true;
  }

  private MediaMappingException(String message, Throwable cause, boolean clientError) {
    super(message, cause);
    this.clientError = clientError;
  }

  /**
   * Creates a {@link MediaMappingException} representing a server-side response serialization or
   * compression failure (HTTP 500 rather than HTTP 400).
   */
  public static MediaMappingException serverWrite(String message, Throwable cause) {
    return new MediaMappingException(message, cause, false);
  }

  /**
   * Returns whether this exception represents an invalid client payload rather than a 500 I/O
   * error.
   */
  public boolean isClientError() {
    return clientError;
  }
}
