package io.kestrel.aot.ratelimit;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares a compile-time enforced token-bucket rate limit on a {@code @Path} controller or route
 * method, compiled directly into {@code *_RouteProvider} with zero runtime reflection.
 */
@Retention(RetentionPolicy.CLASS)
@Target({ElementType.TYPE, ElementType.METHOD})
public @interface RateLimit {

  /** Partition key extraction strategy for AOT rate-limit guards. */
  enum Key {
    /** Partition by client IP ({@code X-Forwarded-For} or {@code remoteAddress}). */
    IP,
    /** Partition by authenticated {@code SecurityContext} principal subject. */
    PRINCIPAL,
    /** Partition by HTTP request header specified via {@link #header()}. */
    HEADER,
    /** Share a single global bucket across all requests. */
    GLOBAL
  }

  /**
   * Maximum requests permitted per {@link #per()} window ({@code >= 1}).
   *
   * @return Sustained permit count.
   */
  int requests();

  /**
   * Positive ISO-8601 duration string defining the refill window (e.g. {@code "PT1M"}).
   *
   * @return Window duration string.
   */
  String per();

  /**
   * Partition key strategy.
   *
   * @return Key strategy (defaults to {@link Key#IP}).
   */
  Key key() default Key.IP;

  /**
   * Request header name when {@link #key()} is {@link Key#HEADER}.
   *
   * @return Header name.
   */
  String header() default "";

  /**
   * Maximum burst capacity ({@code 0} defaults to {@link #requests()}).
   *
   * @return Burst capacity, or {@code 0} for default.
   */
  int burst() default 0;
}
