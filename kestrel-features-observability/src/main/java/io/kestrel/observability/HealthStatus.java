package io.kestrel.observability;

/** Outcome status of a Kestrel {@link HealthCheck}. */
public enum HealthStatus {
  /** Component is healthy and operational. */
  UP,
  /** Component is unhealthy or unavailable. */
  DOWN,
  /** Component is operational with a degraded condition. */
  WARNING
}
