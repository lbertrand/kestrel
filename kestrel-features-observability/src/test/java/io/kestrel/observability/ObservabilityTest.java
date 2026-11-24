package io.kestrel.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.jspecify.annotations.NullUnmarked;
import org.junit.jupiter.api.Test;

class ObservabilityTest {

  @Test
  void defaultsAndImmutableWithersWorkCorrectly() {
    Observability defaults = Observability.defaults();
    assertThat(defaults.endpoint()).isEqualTo("/observe");
    assertThat(defaults.healthEnabled()).isTrue();
    assertThat(defaults.healthDetails()).isTrue();
    assertThat(defaults.systemHealthChecks()).isFalse();
    assertThat(defaults.metricsEnabled()).isTrue();
    assertThat(defaults.tracingEnabled()).isTrue();
    assertThat(defaults.healthChecks()).isEmpty();

    Observability customized =
        defaults
            .endpoint(" /status ")
            .health(false)
            .healthDetails(false)
            .systemHealthChecks(true)
            .metrics(false)
            .tracing(false)
            .livenessCheck("live", HealthResult::up)
            .readinessCheck("ready", () -> HealthResult.down("db down"))
            .startupCheck("startup", () -> HealthResult.warning(Map.of("phase", "warming")))
            .healthCheck("default-ready", () -> HealthResult.up(Map.of("ok", true)));

    assertThat(defaults.endpoint()).isEqualTo("/observe");
    assertThat(defaults.healthChecks()).isEmpty();

    assertThat(customized.endpoint()).isEqualTo("/status");
    assertThat(customized.healthEnabled()).isFalse();
    assertThat(customized.healthDetails()).isFalse();
    assertThat(customized.systemHealthChecks()).isTrue();
    assertThat(customized.metricsEnabled()).isFalse();
    assertThat(customized.tracingEnabled()).isFalse();
    assertThat(customized.healthChecks()).hasSize(4);
    assertThat(customized.healthChecks().get(0).type()).isEqualTo(HealthCheckType.LIVENESS);
    assertThat(customized.healthChecks().get(1).type()).isEqualTo(HealthCheckType.READINESS);
    assertThat(customized.healthChecks().get(2).type()).isEqualTo(HealthCheckType.STARTUP);
    assertThat(customized.healthChecks().get(3).type()).isEqualTo(HealthCheckType.READINESS);
  }

  @Test
  @NullUnmarked
  void validationRejectsInvalidArguments() {
    Observability base = Observability.defaults();

    assertThatThrownBy(() -> base.endpoint(null)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> base.endpoint("   ")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> base.endpoint("observe")).isInstanceOf(IllegalArgumentException.class);

    assertThatThrownBy(() -> base.healthCheck(null, HealthResult::up))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> base.healthCheck("  ", HealthResult::up))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> base.healthCheck("db", null, HealthResult::up))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> base.healthCheck("db", HealthCheckType.READINESS, null))
        .isInstanceOf(NullPointerException.class);

    assertThatThrownBy(() -> new HealthResult(null, Map.of()))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> HealthResult.down((String) null))
        .isInstanceOf(NullPointerException.class);
    assertThat(new HealthResult(HealthStatus.UP, null).details()).isEmpty();
    assertThat(HealthResult.down().status()).isEqualTo(HealthStatus.DOWN);
    assertThat(HealthResult.down(Map.of("code", 500)).details()).containsEntry("code", 500);
  }
}
