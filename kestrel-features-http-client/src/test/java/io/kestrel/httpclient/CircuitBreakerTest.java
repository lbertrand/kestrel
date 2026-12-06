package io.kestrel.httpclient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import io.kestrel.httpclient.CircuitBreaker.State;

import org.junit.jupiter.api.Test;

class CircuitBreakerTest {

  @Test
  void transitionsAcrossClosedOpenHalfOpenAndClosedWithDeterministicClock() {
    MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
    CircuitBreaker cb =
        CircuitBreaker.builder("payments")
            .failureThreshold(2)
            .openDuration(Duration.ofSeconds(10))
            .halfOpenMaxCalls(2)
            .clock(clock)
            .build();

    assertThat(cb.name()).isEqualTo("payments");
    assertThat(cb.failureThreshold()).isEqualTo(2);
    assertThat(cb.openDuration()).isEqualTo(Duration.ofSeconds(10));
    assertThat(cb.halfOpenMaxCalls()).isEqualTo(2);
    assertThat(cb.state()).isEqualTo(State.CLOSED);

    // 1st failure stays CLOSED; success resets consecutive failures
    cb.recordFailure();
    assertThat(cb.state()).isEqualTo(State.CLOSED);
    assertThat(cb.metrics().consecutiveFailures()).isEqualTo(1);
    cb.recordSuccess();
    assertThat(cb.metrics().consecutiveFailures()).isZero();

    // 2 consecutive failures trip to OPEN
    cb.recordFailure();
    cb.recordFailure();
    assertThat(cb.state()).isEqualTo(State.OPEN);

    clock.advance(Duration.ofSeconds(4));
    assertThatThrownBy(cb::beforeCall)
        .isInstanceOf(CircuitOpenException.class)
        .satisfies(
            ex -> {
              CircuitOpenException coe = (CircuitOpenException) ex;
              assertThat(coe.breakerName()).isEqualTo("payments");
              assertThat(coe.remainingOpenDuration()).isEqualTo(Duration.ofSeconds(6));
              assertThat(coe.isTransportError()).isTrue();
            });
    assertThat(cb.metrics().rejectedCount()).isEqualTo(1L);

    // Advance past openDuration -> transitions to HALF_OPEN on beforeCall()
    clock.advance(Duration.ofSeconds(6));
    assertThat(cb.state()).isEqualTo(State.HALF_OPEN);

    cb.beforeCall();
    cb.beforeCall();
    // 3rd concurrent half-open call exceeds halfOpenMaxCalls=2
    assertThatThrownBy(cb::beforeCall).isInstanceOf(CircuitOpenException.class);

    // 2 probe successes close the circuit
    cb.recordSuccess();
    assertThat(cb.state()).isEqualTo(State.HALF_OPEN);
    cb.recordSuccess();
    assertThat(cb.state()).isEqualTo(State.CLOSED);

    // Failure during HALF_OPEN re-opens immediately
    cb.recordFailure();
    cb.recordFailure();
    clock.advance(Duration.ofSeconds(10));
    cb.beforeCall();
    assertThat(cb.state()).isEqualTo(State.HALF_OPEN);
    cb.recordFailure();
    assertThat(cb.state()).isEqualTo(State.OPEN);

    cb.reset();
    assertThat(cb.state()).isEqualTo(State.CLOSED);
  }

  @Test
  void validatesBuilderArguments() {
    assertThatThrownBy(() -> CircuitBreaker.builder(" "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> CircuitBreaker.builder("b").failureThreshold(0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> CircuitBreaker.builder("b").openDuration(Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> CircuitBreaker.builder("b").halfOpenMaxCalls(0))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void ignoresStaleGenerationsAndReleasesHalfOpenPermits() {
    MutableClock clock = new MutableClock(Instant.parse("2026-04-12T10:00:00Z"));
    CircuitBreaker cb =
        CircuitBreaker.builder("gen-test")
            .failureThreshold(1)
            .openDuration(Duration.ofSeconds(5))
            .halfOpenMaxCalls(1)
            .clock(clock)
            .build();

    long closedGen = cb.beforeCall();
    cb.recordFailure(closedGen);
    assertThat(cb.state()).isEqualTo(State.OPEN);

    clock.advance(Duration.ofSeconds(5));
    long halfOpenGen = cb.beforeCall();
    assertThat(cb.state()).isEqualTo(State.HALF_OPEN);

    // Stale CLOSED completion must not trip or reset HALF_OPEN
    cb.recordFailure(closedGen);
    assertThat(cb.state()).isEqualTo(State.HALF_OPEN);

    // Releasing a half-open permit allows another probe without deadlock
    cb.releaseHalfOpenPermit(halfOpenGen);
    long probeGen = cb.beforeCall();
    cb.recordSuccess(probeGen);
    assertThat(cb.state()).isEqualTo(State.CLOSED);
  }

  private static final class MutableClock extends Clock {
    private final AtomicReference<Instant> instant;

    MutableClock(Instant initial) {
      this.instant = new AtomicReference<>(initial);
    }

    void advance(Duration delta) {
      instant.updateAndGet(cur -> cur.plus(delta));
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return instant.get();
    }
  }
}
