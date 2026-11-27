package io.kestrel.concurrency;

/**
 * Function that may throw a checked exception, used by {@link TaskScope#mapAll}.
 *
 * @param <T> Input element type.
 * @param <R> Output result type.
 */
@FunctionalInterface
public interface ThrowingFunction<T, R> {

  /**
   * Applies this function to {@code value}.
   *
   * @param value Input value.
   * @return Mapped result.
   * @throws Exception If mapping fails.
   */
  R apply(T value) throws Exception;
}
