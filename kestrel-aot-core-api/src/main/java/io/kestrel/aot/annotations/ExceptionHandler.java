package io.kestrel.aot.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a public method as a global AOT exception handler.
 *
 * <p>Annotated methods must belong to a public, instantiable class with a no-arg constructor, must
 * accept exactly one {@link Throwable} (or subclass) parameter, and may additionally accept {@link
 * io.kestrel.KestrelRequest} and/or {@link io.kestrel.KestrelResponse}.
 */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.METHOD)
public @interface ExceptionHandler {

  /**
   * The HTTP status code to set before writing the returned response body (or when returning {@code
   * void} without a {@link io.kestrel.KestrelResponse} parameter).
   *
   * @return The HTTP status code (defaults to {@code 500}).
   */
  int status() default 500;
}
