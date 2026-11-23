package io.kestrel.observability;

import java.util.Map;
import java.util.Objects;

/**
 * Immutable result returned by a {@link HealthCheck}.
 *
 * @param status The health check status.
 * @param details Optional structured diagnostic details.
 */
public record HealthResult(HealthStatus status, Map<String, Object> details) {

  /** Validates and defensively copies {@code details}. */
  public HealthResult {
    Objects.requireNonNull(status, "status must not be null");
    details = details == null ? Map.of() : Map.copyOf(details);
  }

  /** Creates an {@link HealthStatus#UP} result with no details. */
  public static HealthResult up() {
    return new HealthResult(HealthStatus.UP, Map.of());
  }

  /** Creates an {@link HealthStatus#UP} result with the given details. */
  public static HealthResult up(Map<String, Object> details) {
    return new HealthResult(HealthStatus.UP, details);
  }

  /** Creates a {@link HealthStatus#DOWN} result with no details. */
  public static HealthResult down() {
    return new HealthResult(HealthStatus.DOWN, Map.of());
  }

  /** Creates a {@link HealthStatus#DOWN} result with a {@code reason} detail entry. */
  public static HealthResult down(String reason) {
    Objects.requireNonNull(reason, "reason must not be null");
    return new HealthResult(HealthStatus.DOWN, Map.of("reason", reason));
  }

  /** Creates a {@link HealthStatus#DOWN} result with the given details. */
  public static HealthResult down(Map<String, Object> details) {
    return new HealthResult(HealthStatus.DOWN, details);
  }

  /** Creates a {@link HealthStatus#WARNING} result with the given details. */
  public static HealthResult warning(Map<String, Object> details) {
    return new HealthResult(HealthStatus.WARNING, details);
  }
}
