package io.kestrel.aot.annotations;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Enables HTTP response compression ({@code gzip} / {@code deflate}) for an application
 * ({@code @Kestrel}), controller ({@code @Path}), or individual route method.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.CLASS)
@Documented
public @interface Compress {

  /** Minimum response body size in bytes before compression is applied (default {@code 1024}). */
  int minBytes() default 1024;
}
