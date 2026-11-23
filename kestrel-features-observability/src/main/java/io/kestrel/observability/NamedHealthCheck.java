package io.kestrel.observability;

import java.util.Objects;

/**
 * Immutable named health check registration entry.
 *
 * @param name Unique check name exposed in health payloads.
 * @param type Probe type (liveness, readiness, or startup).
 * @param check The health check probe implementation.
 */
public record NamedHealthCheck(String name, HealthCheckType type, HealthCheck check) {

  /** Validates and normalizes the named health check entry. */
  public NamedHealthCheck {
    if (name == null || name.isBlank()) {
      throw new IllegalArgumentException("name must not be null or blank");
    }
    Objects.requireNonNull(type, "type must not be null");
    Objects.requireNonNull(check, "check must not be null");
    name = name.trim();
  }
}
