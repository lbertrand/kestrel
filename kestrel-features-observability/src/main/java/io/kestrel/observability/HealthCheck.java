package io.kestrel.observability;

/** Functional health check probe registered with {@link Observability}. */
@FunctionalInterface
public interface HealthCheck {

  /**
   * Executes the health check and returns its current status and details.
   *
   * @return The {@link HealthResult}.
   */
  HealthResult check();
}
