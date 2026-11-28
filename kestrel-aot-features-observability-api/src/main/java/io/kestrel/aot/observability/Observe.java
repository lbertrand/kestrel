package io.kestrel.aot.observability;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Configures Kestrel observability endpoints for a {@code @Kestrel} application at build time. */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.TYPE)
public @interface Observe {

  /** Base path under which observability endpoints are mounted. */
  String endpoint() default "/observe";

  /** Whether health check endpoints are enabled. */
  boolean health() default true;

  /** Whether detailed diagnostic payloads are included in health responses. */
  boolean healthDetails() default true;

  /** Whether built-in system health checks are enabled. */
  boolean systemHealthChecks() default false;

  /** Whether the metrics endpoint is enabled. */
  boolean metrics() default true;

  /** Whether tracing observer integration is enabled. */
  boolean tracing() default true;

  /** Whether structured JSON log formatting ({@code KestrelLogging.enableJson()}) is enabled. */
  boolean jsonLogging() default false;

  /** Whether structured HTTP access logging ({@code AccessLogFilter.defaults()}) is enabled. */
  boolean accessLog() default false;
}
