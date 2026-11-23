package io.kestrel.aot.observability;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Marks a {@code io.kestrel.observability.HealthCheck} implementation for AOT registration. */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.TYPE)
public @interface HealthCheck {

  /** Unique name of the health check. */
  String name();

  /** Probe type for this health check. */
  Type type() default Type.READINESS;

  /** Probe classification matching {@code io.kestrel.observability.HealthCheckType}. */
  enum Type {
    /** Liveness probe. */
    LIVENESS,
    /** Readiness probe. */
    READINESS,
    /** Startup probe. */
    STARTUP
  }
}
