package io.kestrel.aot.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Bounds concurrent in-flight executions for an annotated {@code @Path} controller/route method or
 * {@code @HttpClient} interface/method using a lock-free {@code Bulkhead}.
 */
@Retention(RetentionPolicy.CLASS)
@Target({ElementType.TYPE, ElementType.METHOD})
public @interface Bulkhead {

  /**
   * Maximum simultaneous executions permitted ({@code >= 1}).
   *
   * @return Maximum concurrency limit.
   */
  int maxConcurrent();

  /**
   * Maximum ISO-8601 duration to wait for a permit before failing with {@code
   * BulkheadFullException} (default {@code "PT0S"} for fail-fast).
   *
   * @return Non-negative ISO-8601 duration string.
   */
  String maxWait() default "PT0S";

  /**
   * Optional logical bulkhead name (defaults to controller/client and method name).
   *
   * @return Logical bulkhead name.
   */
  String name() default "";
}
