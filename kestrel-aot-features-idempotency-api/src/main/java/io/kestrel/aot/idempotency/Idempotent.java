package io.kestrel.aot.idempotency;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Enables compile-time wired {@code Idempotency-Key} deduplication, payload fingerprinting, and
 * response replay on a {@code @Post}, {@code @Put}, or {@code @Patch} route method.
 */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.METHOD)
public @interface Idempotent {

  /**
   * Positive ISO-8601 duration string for cached idempotency responses (defaults to 24 hours).
   *
   * @return TTL duration string.
   */
  String ttl() default "PT24H";

  /**
   * Whether requests missing the idempotency header should be rejected with HTTP {@code 400}.
   *
   * @return {@code true} to require the header.
   */
  boolean required() default false;

  /**
   * Non-blank request header name carrying the client idempotency key.
   *
   * @return Header name.
   */
  String header() default "Idempotency-Key";
}
