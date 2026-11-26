package io.kestrel.security;

/** Exception thrown when a request lacks valid authentication credentials (HTTP 401). */
public class UnauthorizedException extends RuntimeException {

  /** Creates an {@link UnauthorizedException} with the given message. */
  public UnauthorizedException(String message) {
    super(message);
  }

  /** Creates an {@link UnauthorizedException} with the given message and cause. */
  public UnauthorizedException(String message, Throwable cause) {
    super(message, cause);
  }
}
