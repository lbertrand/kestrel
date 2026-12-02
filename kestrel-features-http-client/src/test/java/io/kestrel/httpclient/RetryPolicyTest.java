package io.kestrel.httpclient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;

import io.kestrel.HttpMethod;

import org.junit.jupiter.api.Test;

class RetryPolicyTest {

  @Test
  void defaultsAndNoneAreConfiguredCorrectly() {
    RetryPolicy defaults = RetryPolicy.defaults();
    assertThat(defaults.maxAttempts()).isEqualTo(3);
    assertThat(defaults.initialBackoff()).isEqualTo(Duration.ofMillis(100));
    assertThat(defaults.maxBackoff()).isEqualTo(Duration.ofSeconds(2));
    assertThat(defaults.multiplier()).isEqualTo(2.0);
    assertThat(defaults.jitterFactor()).isEqualTo(0.2);
    assertThat(defaults.retryOnStatuses()).containsExactlyInAnyOrder(429, 502, 503, 504);
    assertThat(defaults.retryOnNetworkErrors()).isTrue();
    assertThat(defaults.retryNonIdempotent()).isFalse();
    assertThat(defaults.retryMethods())
        .containsExactlyInAnyOrder(HttpMethod.GET, HttpMethod.PUT, HttpMethod.DELETE);

    assertThat(defaults.isMethodRetryable(HttpMethod.GET)).isTrue();
    assertThat(defaults.isMethodRetryable(HttpMethod.PUT)).isTrue();
    assertThat(defaults.isMethodRetryable(HttpMethod.DELETE)).isTrue();
    assertThat(defaults.isMethodRetryable(HttpMethod.POST)).isFalse();
    assertThat(defaults.isMethodRetryable(HttpMethod.PATCH)).isFalse();

    assertThat(defaults.shouldRetryStatus(503)).isTrue();
    assertThat(defaults.shouldRetryStatus(400)).isFalse();

    RetryPolicy none = RetryPolicy.none();
    assertThat(none.maxAttempts()).isEqualTo(1);
  }

  @Test
  void computesExponentialBackoffJitterAndRetryAfter() {
    RetryPolicy policy =
        RetryPolicy.builder()
            .maxAttempts(4)
            .initialBackoff(Duration.ofMillis(100))
            .maxBackoff(Duration.ofMillis(350))
            .multiplier(2.0)
            .jitterFactor(0.2)
            .retryOnNetworkErrors(false)
            .retryNonIdempotent(true)
            .build();

    assertThat(policy.retryOnNetworkErrors()).isFalse();
    assertThat(policy.isMethodRetryable(HttpMethod.POST)).isTrue();
    assertThat(policy.computeDelay(1, null, () -> 0.5)).isEqualTo(Duration.ofMillis(100));
    assertThat(policy.computeDelay(2, null, () -> 0.5)).isEqualTo(Duration.ofMillis(200));
    // Capped at maxBackoff (350ms), jitter at 0.0 => 350 * 0.8 = 280ms; at 1.0 => capped at 350ms
    assertThat(policy.computeDelay(3, null, () -> 0.0)).isEqualTo(Duration.ofMillis(280));
    assertThat(policy.computeDelay(3, null, () -> 1.0)).isEqualTo(Duration.ofMillis(350));

    // Retry-After is honored and capped by maxBackoff
    assertThat(policy.computeDelay(1, Duration.ofMillis(150), () -> 0.0))
        .isEqualTo(Duration.ofMillis(150));
    assertThat(policy.computeDelay(1, Duration.ofSeconds(10), () -> 0.0))
        .isEqualTo(Duration.ofMillis(350));

    assertThat(RetryPolicy.parseRetryAfter(Optional.empty())).isNull();
    assertThat(RetryPolicy.parseRetryAfter(Optional.of("  "))).isNull();
    assertThat(RetryPolicy.parseRetryAfter(Optional.of("abc"))).isNull();
    assertThat(RetryPolicy.parseRetryAfter(Optional.of("-5"))).isNull();
    assertThat(RetryPolicy.parseRetryAfter(Optional.of("3"))).isEqualTo(Duration.ofSeconds(3));
  }

  @Test
  void validatesBuilderBounds() {
    assertThatThrownBy(() -> RetryPolicy.builder().maxAttempts(0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> RetryPolicy.builder().initialBackoff(Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> RetryPolicy.builder().maxBackoff(Duration.ofMillis(-1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> RetryPolicy.builder().multiplier(0.5))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> RetryPolicy.builder().jitterFactor(-0.1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> RetryPolicy.builder().jitterFactor(1.1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> RetryPolicy.builder().retryOnStatuses(Set.of(99)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> RetryPolicy.builder().retryOnStatuses(Set.of(600)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(RetryPolicy.builder().retryOnStatuses(Set.of(100, 599)).build().retryOnStatuses())
        .containsExactlyInAnyOrder(100, 599);
    assertThat(RetryPolicy.builder().multiplier(1.0).jitterFactor(0.0).build().jitterFactor())
        .isZero();
    assertThat(RetryPolicy.builder().jitterFactor(1.0).build().jitterFactor()).isEqualTo(1.0);
    assertThat(RetryPolicy.builder().retryMethods(Set.of()).build().retryMethods()).isEmpty();
    assertThat(
            RetryPolicy.builder()
                .retryMethods(Set.of(HttpMethod.POST))
                .build()
                .isMethodRetryable(HttpMethod.POST))
        .isTrue();
    assertThatThrownBy(
            () ->
                RetryPolicy.builder()
                    .initialBackoff(Duration.ofSeconds(2))
                    .maxBackoff(Duration.ofMillis(500))
                    .build())
        .isInstanceOf(IllegalArgumentException.class);
  }
}
