package io.kestrel.aot.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Binds a public Java {@code record} (or injects it into a controller constructor or route
 * parameter) from {@link io.kestrel.Config} using compile-time code generation.
 */
@Retention(RetentionPolicy.CLASS)
@Target({ElementType.TYPE, ElementType.PARAMETER})
public @interface ConfigPrefix {

  /**
   * Configuration key prefix (for example {@code "app.db"}). When omitted on a parameter, the
   * target record type's {@code @ConfigPrefix} value is used.
   *
   * @return The configuration key prefix.
   */
  String value() default "";
}
