package io.kestrel.cache;

/**
 * Unchecked exception wrapping a checked exception thrown by a cache loader during {@link
 * Cache#get(Object, java.util.concurrent.Callable)}.
 */
public final class CacheLoadException extends RuntimeException {

  /**
   * Creates a {@link CacheLoadException} wrapping {@code cause}.
   *
   * @param message Failure description.
   * @param cause Underlying checked exception thrown by the loader.
   */
  public CacheLoadException(String message, Throwable cause) {
    super(message, cause);
  }
}
