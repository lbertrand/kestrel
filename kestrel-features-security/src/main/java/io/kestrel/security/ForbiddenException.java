package io.kestrel.security;

/** Exception thrown when an authenticated caller lacks required permissions or roles (HTTP 403). */
public class ForbiddenException extends RuntimeException {

  /** Creates a {@link ForbiddenException} with the given message. */
  public ForbiddenException(String message) {
    super(message);
  }

  /** Creates a {@link ForbiddenException} with the given message and cause. */
  public ForbiddenException(String message, Throwable cause) {
    super(message, cause);
  }
}
