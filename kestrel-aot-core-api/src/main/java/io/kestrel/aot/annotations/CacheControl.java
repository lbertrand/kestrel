package io.kestrel.aot.annotations;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Configures HTTP {@code Cache-Control} headers and optional automatic {@code ETag} / {@code 304
 * Not Modified} conditional caching for a {@code @Path} controller or route method.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.CLASS)
@Documented
public @interface CacheControl {

  /** Optional {@code max-age} ISO-8601 duration (e.g., {@code "PT5M"}). */
  String maxAge() default "";

  /** Adds the {@code public} directive. */
  boolean isPublic() default false;

  /** Adds the {@code no-store} directive. */
  boolean noStore() default false;

  /** Adds the {@code no-cache} directive. */
  boolean noCache() default false;

  /** Adds the {@code must-revalidate} directive. */
  boolean mustRevalidate() default false;

  /** Enables automatic SHA-256 {@code ETag} generation and {@code If-None-Match} {@code 304}. */
  boolean etag() default false;
}
