package io.kestrel.aot.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Binds a {@code io.kestrel.PageRequest} route parameter from {@code offset} and {@code limit}
 * query parameters with compile-time validated defaults and DoS clamping.
 */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.PARAMETER)
public @interface Pagination {

  /**
   * Default page size when the {@code limit} query parameter is omitted ({@code >= 1}).
   *
   * @return Default limit.
   */
  int defaultLimit() default 20;

  /**
   * Maximum permitted page size ({@code >= defaultLimit}).
   *
   * @return Maximum limit.
   */
  int maxLimit() default 100;
}
