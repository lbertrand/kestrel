package io.kestrel.observability;

/** Probe classification for a Kestrel {@link HealthCheck}. */
public enum HealthCheckType {
  /** Liveness probe ({@code /observe/health/live}). */
  LIVENESS,
  /** Readiness probe ({@code /observe/health/ready}). */
  READINESS,
  /** Startup probe ({@code /observe/health/started}). */
  STARTUP
}
