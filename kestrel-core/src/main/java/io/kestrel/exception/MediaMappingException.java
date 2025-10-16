package io.kestrel.exception;

/**
 * A runtime exception thrown when there is an error during media serialization or deserialization.
 * This exception wraps the underlying cause of the error.
 */
public class MediaMappingException extends RuntimeException {

  public MediaMappingException(String message, Throwable cause) {
    super(message, cause);
  }
}
