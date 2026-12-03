package io.kestrel.aot.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Enables size- and part-bounded {@code multipart/form-data} parsing for a route handler method.
 */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.METHOD)
public @interface Multipart {

  /**
   * Maximum total request body bytes permitted ({@code >= 1}, default 10 MiB).
   *
   * @return Maximum byte limit.
   */
  long maxBytes() default 10_485_760L;

  /**
   * Maximum number of multipart parts permitted ({@code >= 1}, default 16).
   *
   * @return Maximum part count.
   */
  int maxParts() default 16;
}
