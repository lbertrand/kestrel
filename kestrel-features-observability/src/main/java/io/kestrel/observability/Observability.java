package io.kestrel.observability;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import io.kestrel.helidon.HelidonServerFeature;

import io.helidon.health.HealthCheckResponse;
import io.helidon.webserver.observe.ObserveFeature;
import io.helidon.webserver.observe.health.HealthObserver;
import io.helidon.webserver.observe.metrics.MetricsObserver;
import io.helidon.webserver.observe.tracing.TracingObserver;
import io.helidon.webserver.spi.ServerFeature;

/**
 * Configures observability endpoints (health checks, metrics, and tracing) for Kestrel
 * applications.
 *
 * <p>Instances are immutable and safe to share across virtual threads.
 */
public final class Observability implements HelidonServerFeature {

  /** Default base path under which observability endpoints are mounted. */
  public static final String DEFAULT_ENDPOINT = "/observe";

  private final String endpoint;
  private final boolean healthEnabled;
  private final boolean healthDetails;
  private final boolean systemHealthChecks;
  private final boolean metricsEnabled;
  private final boolean tracingEnabled;
  private final List<NamedHealthCheck> healthChecks;

  private Observability(
      String endpoint,
      boolean healthEnabled,
      boolean healthDetails,
      boolean systemHealthChecks,
      boolean metricsEnabled,
      boolean tracingEnabled,
      List<NamedHealthCheck> healthChecks) {
    this.endpoint = endpoint;
    this.healthEnabled = healthEnabled;
    this.healthDetails = healthDetails;
    this.systemHealthChecks = systemHealthChecks;
    this.metricsEnabled = metricsEnabled;
    this.tracingEnabled = tracingEnabled;
    this.healthChecks = List.copyOf(healthChecks);
  }

  /**
   * Creates an {@link Observability} configuration with health, health details, metrics, and
   * tracing enabled under {@value #DEFAULT_ENDPOINT}, and system health checks disabled.
   *
   * @return A default {@link Observability} instance.
   */
  public static Observability defaults() {
    return new Observability(DEFAULT_ENDPOINT, true, true, false, true, true, List.of());
  }

  /**
   * Configures the base endpoint path for observability routes (e.g., {@code "/observe"}).
   *
   * @param endpoint Non-blank path starting with {@code '/'}.
   * @return A new {@link Observability} instance with the updated endpoint.
   */
  public Observability endpoint(String endpoint) {
    if (endpoint == null || endpoint.isBlank()) {
      throw new IllegalArgumentException("endpoint must not be null or blank");
    }
    String trimmed = endpoint.trim();
    if (!trimmed.startsWith("/")) {
      throw new IllegalArgumentException("endpoint must start with '/': " + trimmed);
    }
    return new Observability(
        trimmed,
        healthEnabled,
        healthDetails,
        systemHealthChecks,
        metricsEnabled,
        tracingEnabled,
        healthChecks);
  }

  /** Returns the configured base observability endpoint path. */
  public String endpoint() {
    return endpoint;
  }

  /**
   * Enables or disables health check endpoints ({@code <endpoint>/health}).
   *
   * @param enabled {@code true} to enable health endpoints.
   * @return A new {@link Observability} instance.
   */
  public Observability health(boolean enabled) {
    return new Observability(
        endpoint,
        enabled,
        healthDetails,
        systemHealthChecks,
        metricsEnabled,
        tracingEnabled,
        healthChecks);
  }

  /**
   * Enables or disables detailed diagnostic payloads on health endpoints.
   *
   * @param details {@code true} to include health check details.
   * @return A new {@link Observability} instance.
   */
  public Observability healthDetails(boolean details) {
    return new Observability(
        endpoint,
        healthEnabled,
        details,
        systemHealthChecks,
        metricsEnabled,
        tracingEnabled,
        healthChecks);
  }

  /** Returns whether health check details are included in responses. */
  public boolean healthDetails() {
    return healthDetails;
  }

  /**
   * Enables or disables built-in Helidon system health checks (heap, deadlock, disk space).
   *
   * @param enabled {@code true} to enable system health checks.
   * @return A new {@link Observability} instance.
   */
  public Observability systemHealthChecks(boolean enabled) {
    return new Observability(
        endpoint,
        healthEnabled,
        healthDetails,
        enabled,
        metricsEnabled,
        tracingEnabled,
        healthChecks);
  }

  /** Returns whether built-in system health checks are enabled. */
  public boolean systemHealthChecks() {
    return systemHealthChecks;
  }

  /**
   * Enables or disables the metrics endpoint ({@code <endpoint>/metrics}).
   *
   * @param enabled {@code true} to enable metrics.
   * @return A new {@link Observability} instance.
   */
  public Observability metrics(boolean enabled) {
    return new Observability(
        endpoint,
        healthEnabled,
        healthDetails,
        systemHealthChecks,
        enabled,
        tracingEnabled,
        healthChecks);
  }

  /**
   * Enables or disables Helidon tracing observer integration.
   *
   * @param enabled {@code true} to enable tracing integration.
   * @return A new {@link Observability} instance.
   */
  public Observability tracing(boolean enabled) {
    return new Observability(
        endpoint,
        healthEnabled,
        healthDetails,
        systemHealthChecks,
        metricsEnabled,
        enabled,
        healthChecks);
  }

  /**
   * Registers a {@link HealthCheckType#READINESS} health check.
   *
   * @param name Unique check name.
   * @param check Health check implementation.
   * @return A new {@link Observability} instance including this check.
   */
  public Observability healthCheck(String name, HealthCheck check) {
    return healthCheck(name, HealthCheckType.READINESS, check);
  }

  /**
   * Registers a named health check of the specified {@link HealthCheckType}.
   *
   * @param name Unique check name.
   * @param type Probe type.
   * @param check Health check implementation.
   * @return A new {@link Observability} instance including this check.
   */
  public Observability healthCheck(String name, HealthCheckType type, HealthCheck check) {
    List<NamedHealthCheck> updated = new ArrayList<>(healthChecks);
    updated.add(new NamedHealthCheck(name, type, check));
    return new Observability(
        endpoint,
        healthEnabled,
        healthDetails,
        systemHealthChecks,
        metricsEnabled,
        tracingEnabled,
        updated);
  }

  /** Registers a {@link HealthCheckType#LIVENESS} health check. */
  public Observability livenessCheck(String name, HealthCheck check) {
    return healthCheck(name, HealthCheckType.LIVENESS, check);
  }

  /** Registers a {@link HealthCheckType#READINESS} health check. */
  public Observability readinessCheck(String name, HealthCheck check) {
    return healthCheck(name, HealthCheckType.READINESS, check);
  }

  /** Registers a {@link HealthCheckType#STARTUP} health check. */
  public Observability startupCheck(String name, HealthCheck check) {
    return healthCheck(name, HealthCheckType.STARTUP, check);
  }

  /** Returns whether health endpoints are enabled. */
  public boolean healthEnabled() {
    return healthEnabled;
  }

  /** Returns whether metrics endpoints are enabled. */
  public boolean metricsEnabled() {
    return metricsEnabled;
  }

  /** Returns whether tracing observer integration is enabled. */
  public boolean tracingEnabled() {
    return tracingEnabled;
  }

  /** Returns the immutable list of registered custom health checks. */
  public List<NamedHealthCheck> healthChecks() {
    return healthChecks;
  }

  @Override
  public ServerFeature helidonFeature() {
    var builder = ObserveFeature.builder().endpoint(endpoint).observersDiscoverServices(false);
    if (healthEnabled) {
      builder.addObserver(buildHealthObserver());
    }
    if (metricsEnabled) {
      builder.addObserver(MetricsObserver.builder().build());
    }
    if (tracingEnabled) {
      builder.addObserver(TracingObserver.builder().build());
    }
    return builder.build();
  }

  private HealthObserver buildHealthObserver() {
    var healthBuilder =
        HealthObserver.builder().details(healthDetails).useSystemServices(systemHealthChecks);
    for (NamedHealthCheck entry : healthChecks) {
      healthBuilder.addCheck(adaptCheck(entry));
    }
    return healthBuilder.build();
  }

  private static io.helidon.health.HealthCheck adaptCheck(NamedHealthCheck entry) {
    io.helidon.health.HealthCheckType helidonType =
        switch (entry.type()) {
          case LIVENESS -> io.helidon.health.HealthCheckType.LIVENESS;
          case READINESS -> io.helidon.health.HealthCheckType.READINESS;
          case STARTUP -> io.helidon.health.HealthCheckType.STARTUP;
        };
    return new HelidonHealthCheckAdapter(entry, helidonType);
  }

  private static final class HelidonHealthCheckAdapter implements io.helidon.health.HealthCheck {

    private final NamedHealthCheck entry;
    private final io.helidon.health.HealthCheckType helidonType;

    private HelidonHealthCheckAdapter(
        NamedHealthCheck entry, io.helidon.health.HealthCheckType helidonType) {
      this.entry = entry;
      this.helidonType = helidonType;
    }

    @Override
    public String name() {
      return entry.name();
    }

    @Override
    public io.helidon.health.HealthCheckType type() {
      return helidonType;
    }

    @Override
    public HealthCheckResponse call() {
      HealthResult result = Objects.requireNonNull(entry.check().check(), "HealthResult is null");
      HealthCheckResponse.Builder response =
          HealthCheckResponse.builder().status(toHelidonStatus(result.status()));
      for (Map.Entry<String, Object> detail : result.details().entrySet()) {
        switch (detail.getValue()) {
          case Boolean b -> response.detail(detail.getKey(), b);
          case Long l -> response.detail(detail.getKey(), l);
          case Integer i -> response.detail(detail.getKey(), i.longValue());
          default -> response.detail(detail.getKey(), String.valueOf(detail.getValue()));
        }
      }
      return response.build();
    }
  }

  private static HealthCheckResponse.Status toHelidonStatus(HealthStatus status) {
    return switch (status) {
      case UP, WARNING -> HealthCheckResponse.Status.UP;
      case DOWN -> HealthCheckResponse.Status.DOWN;
    };
  }
}
