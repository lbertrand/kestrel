package io.kestrel.concurrency;

/**
 * Unchecked exception thrown when a {@link TaskScope} or one of its {@link Subtask}s fails or is
 * cancelled before completing.
 */
public class ScopeException extends RuntimeException {

  /**
   * Creates a {@link ScopeException} with the given detail message.
   *
   * @param message Detail message.
   */
  public ScopeException(String message) {
    super(message);
  }

  /**
   * Creates a {@link ScopeException} wrapping a checked cause.
   *
   * @param cause Underlying failure cause.
   */
  public ScopeException(Throwable cause) {
    super(cause);
  }

  /**
   * Creates a {@link ScopeException} with a detail message and cause.
   *
   * @param message Detail message.
   * @param cause Underlying failure cause.
   */
  public ScopeException(String message, Throwable cause) {
    super(message, cause);
  }
}
