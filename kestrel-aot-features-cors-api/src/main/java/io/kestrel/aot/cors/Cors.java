package io.kestrel.aot.cors;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Declares Cross-Origin Resource Sharing (CORS) policy on a {@code @Kestrel} AOT application. */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.TYPE)
public @interface Cors {

  /**
   * Allowed origins (e.g., {@code "https://app.example.com"}) or {@code "*"}.
   *
   * @return Allowed origin list.
   */
  String[] allowedOrigins() default {};

  /**
   * Allowed HTTP methods (defaults to standard methods when omitted).
   *
   * @return Allowed HTTP method names.
   */
  String[] allowedMethods() default {};

  /**
   * Allowed request headers (defaults to {@code "*"} when omitted).
   *
   * @return Allowed request header names.
   */
  String[] allowedHeaders() default {};

  /**
   * Response headers exposed via {@code Access-Control-Expose-Headers}.
   *
   * @return Exposed response header names.
   */
  String[] exposedHeaders() default {};

  /**
   * Whether credentials (cookies, authorization headers) are allowed.
   *
   * @return {@code true} to allow credentials.
   */
  boolean allowCredentials() default false;

  /**
   * Preflight cache duration in seconds ({@code -1} leaves {@code Access-Control-Max-Age} unset).
   *
   * @return Preflight max age in seconds, or {@code -1}.
   */
  long maxAgeSeconds() default -1L;
}
