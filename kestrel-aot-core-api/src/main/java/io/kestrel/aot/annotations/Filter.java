package io.kestrel.aot.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a {@code io.kestrel.KestrelFilter} implementation for compile-time wiring into the
 * generated {@code *_AotApplication}.
 */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.TYPE)
public @interface Filter {

  /**
   * Optional path prefix to scope this filter (for example {@code "/api"} or {@code "/api/*"}).
   * Defaults to {@code ""} (applies globally to all routes).
   *
   * @return The path prefix, or empty string for all routes.
   */
  String path() default "";

  /**
   * Execution order of this filter. Lower values execute earlier in the filter chain.
   *
   * @return Filter order value.
   */
  int order() default 0;
}
