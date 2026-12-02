package io.kestrel.aot.httpclient;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Attaches a lock-free {@code CircuitBreaker} to an {@code @HttpClient}-annotated interface. */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.TYPE)
public @interface CircuitBreaker {

  /** Consecutive failures required to open the circuit ({@code >= 1}). */
  int failureThreshold() default 5;

  /** ISO-8601 duration the circuit remains {@code OPEN} before probing {@code HALF_OPEN}. */
  String openDuration() default "PT30S";

  /** Maximum concurrent probe calls permitted in {@code HALF_OPEN} state ({@code >= 1}). */
  int halfOpenMaxCalls() default 1;

  /** Optional logical circuit breaker name (defaults to client interface simple name). */
  String name() default "";
}
