package io.kestrel.aot.httpclient;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Configures compile-time-validated {@code RetryPolicy} defaults for an {@code @HttpClient}
 * interface or overrides them on an individual client method.
 */
@Retention(RetentionPolicy.CLASS)
@Target({ElementType.TYPE, ElementType.METHOD})
public @interface Retry {

  /** Maximum total attempts including the initial call ({@code >= 1}). */
  int maxAttempts() default 3;

  /** Initial backoff ISO-8601 duration before the first retry. */
  String initialBackoff() default "PT0.1S";

  /** Maximum backoff ISO-8601 duration cap. */
  String maxBackoff() default "PT2S";

  /** Exponential backoff multiplier ({@code >= 1.0}). */
  double multiplier() default 2.0;

  /** Jitter factor in {@code [0.0, 1.0]}. */
  double jitter() default 0.2;

  /** HTTP status codes that trigger retries. */
  int[] statuses() default {429, 502, 503, 504};

  /** Whether transport/network errors trigger retries. */
  boolean retryOnNetworkErrors() default true;

  /** Whether non-idempotent methods ({@code POST}, {@code PATCH}) may be retried. */
  boolean retryNonIdempotent() default false;
}
