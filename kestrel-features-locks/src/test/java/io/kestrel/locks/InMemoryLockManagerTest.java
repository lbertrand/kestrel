package io.kestrel.locks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import io.kestrel.observability.HealthResult;
import io.kestrel.observability.HealthStatus;

import org.junit.jupiter.api.Test;

class InMemoryLockManagerTest {

  @Test
  void acquiresRenewsExpiresAndReleasesWithMonotonicFencingTokens() {
    MutableClock clock = new MutableClock(1_000L);
    InMemoryLockManager manager =
        InMemoryLockManager.builder()
            .ownerId("pod-1")
            .clock(clock)
            .retryInterval(Duration.ofMillis(5))
            .build();

    LockLease first = manager.tryAcquire("job-a", Duration.ofMillis(100)).orElseThrow();
    assertThat(first.name()).isEqualTo("job-a");
    assertThat(first.ownerId()).isEqualTo("pod-1");
    assertThat(first.fencingToken()).isEqualTo(1L);
    assertThat(first.isExpired(clock.instant())).isFalse();
    assertThat(manager.activeLockCount()).isEqualTo(1L);

    // Contended while active
    assertThat(manager.tryAcquire("job-a", Duration.ofMillis(100))).isEmpty();
    assertThatThrownBy(() -> manager.acquire("job-a", Duration.ofMillis(50), Duration.ZERO))
        .isInstanceOf(LockBusyException.class)
        .satisfies(
            ex -> {
              LockBusyException busy = (LockBusyException) ex;
              assertThat(busy.lockName()).isEqualTo("job-a");
              assertThat(busy.waitTimeout()).isEqualTo(Duration.ZERO);
            });

    // Renew extends expiry
    assertThat(manager.renew(first, Duration.ofMillis(200))).isTrue();
    clock.advanceMillis(120);
    assertThat(manager.tryAcquire("job-a", Duration.ofMillis(50))).isEmpty();

    // Release frees lock
    manager.release(first);
    assertThat(manager.activeLockCount()).isZero();
    assertThat(manager.renew(first, Duration.ofMillis(50))).isFalse();

    // Re-acquire increments fencing token
    LockLease second = manager.tryAcquire("job-a", Duration.ofMillis(100)).orElseThrow();
    assertThat(second.fencingToken()).isEqualTo(2L);

    // Releasing with stale token is a no-op
    manager.release(first);
    assertThat(manager.activeLockCount()).isEqualTo(1L);

    // Expiry takeover increments fencing token
    clock.advanceMillis(100);
    assertThat(second.isExpired(clock.instant())).isTrue();
    assertThat(manager.activeLockCount()).isZero();
    LockLease third = manager.tryAcquire("job-a", Duration.ofMillis(100)).orElseThrow();
    assertThat(third.fencingToken()).isEqualTo(3L);
  }

  @Test
  void supportsWithLockTryWithLockAutoRenewAndPolling() throws Exception {
    InMemoryLockManager manager =
        InMemoryLockManager.builder().retryInterval(Duration.ofMillis(5)).autoRenew(true).build();

    String res =
        manager.withLock(
            "report",
            Duration.ofMillis(60),
            Duration.ofMillis(200),
            () -> {
              try {
                Thread.sleep(90);
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
              }
              return "done";
            });
    assertThat(res).isEqualTo("done");
    assertThat(manager.activeLockCount()).isZero();

    AtomicBoolean ran = new AtomicBoolean(false);
    manager.withLockVoid("void-job", Duration.ofSeconds(1), Duration.ZERO, () -> ran.set(true));
    assertThat(ran.get()).isTrue();

    Optional<String> tryOk = manager.tryWithLock("try-job", Duration.ofSeconds(1), () -> "ok");
    assertThat(tryOk).contains("ok");

    AtomicBoolean tryVoidRan = new AtomicBoolean(false);
    assertThat(
            manager.tryWithLockVoid("try-void", Duration.ofSeconds(1), () -> tryVoidRan.set(true)))
        .isTrue();
    assertThat(tryVoidRan.get()).isTrue();

    // Polling succeeds when holder releases concurrently
    LockLease held = manager.tryAcquire("shared", Duration.ofSeconds(5)).orElseThrow();
    Thread.ofVirtual()
        .start(
            () -> {
              try {
                Thread.sleep(30);
              } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
              }
              manager.release(held);
            });
    LockLease acquiredAfterWait =
        manager.acquire("shared", Duration.ofSeconds(1), Duration.ofSeconds(2));
    assertThat(acquiredAfterWait.fencingToken()).isGreaterThan(held.fencingToken());
    manager.release(acquiredAfterWait);

    // Polling times out when never released
    LockLease pinned = manager.tryAcquire("pinned", Duration.ofSeconds(5)).orElseThrow();
    assertThatThrownBy(
            () -> manager.acquire("pinned", Duration.ofSeconds(1), Duration.ofMillis(25)))
        .isInstanceOf(LockBusyException.class);
    assertThat(manager.tryWithLock("pinned", Duration.ofSeconds(1), () -> "nope")).isEmpty();
    assertThat(manager.tryWithLockVoid("pinned", Duration.ofSeconds(1), () -> {})).isFalse();
    manager.release(pinned);

    LockHealthCheck health = LockHealthCheck.of(manager);
    HealthResult hr = health.check();
    assertThat(hr.status()).isEqualTo(HealthStatus.UP);
    assertThat(hr.details()).containsEntry("activeLockCount", 0L);
  }

  @Test
  void validatesLockLeaseAndBuilderInputs() {
    Instant now = Instant.now();
    assertThatThrownBy(() -> new LockLease(" ", "o", 1, now))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new LockLease("n", " ", 1, now))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new LockLease("n", "o", 0, now))
        .isInstanceOf(IllegalArgumentException.class);

    InMemoryLockManager manager = InMemoryLockManager.create();
    assertThatThrownBy(() -> manager.tryAcquire(" ", Duration.ofSeconds(1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> manager.tryAcquire("n", Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> manager.acquire("n", Duration.ofSeconds(1), Duration.ofSeconds(-1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> InMemoryLockManager.builder().ownerId(" "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> InMemoryLockManager.builder().retryInterval(Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void exercisesDefaultLockManagerMethodsAndInterruptedPolling() {
    InMemoryLockManager delegate = InMemoryLockManager.create();
    LockManager defaultSpi =
        new LockManager() {
          @Override
          public Optional<LockLease> tryAcquire(String name, Duration lease) {
            return delegate.tryAcquire(name, lease);
          }

          @Override
          public LockLease acquire(String name, Duration lease, Duration waitTimeout) {
            return delegate.acquire(name, lease, waitTimeout);
          }

          @Override
          public boolean renew(LockLease lease, Duration extension) {
            return delegate.renew(lease, extension);
          }

          @Override
          public void release(LockLease lease) {
            delegate.release(lease);
          }
        };

    String leaseName =
        defaultSpi.withLockLease(
            "default-spi-lock", Duration.ofSeconds(1), Duration.ZERO, LockLease::name);
    assertThat(leaseName).isEqualTo("default-spi-lock");
    assertThat(delegate.activeLockCount()).isZero();
    assertThat(defaultSpi.activeLockCount()).isZero();
    assertThat(defaultSpi.isHealthy()).isTrue();

    LockLease held = delegate.tryAcquire("interrupted-lock", Duration.ofSeconds(5)).orElseThrow();
    try {
      Thread.currentThread().interrupt();
      assertThatThrownBy(
              () ->
                  delegate.acquire(
                      "interrupted-lock", Duration.ofSeconds(1), Duration.ofSeconds(1)))
          .isInstanceOf(LockBusyException.class);
      assertThat(Thread.interrupted()).isTrue();
    } finally {
      Thread.interrupted();
      delegate.release(held);
    }
  }

  private static final class MutableClock extends Clock {
    private final AtomicLong millis;

    MutableClock(long initialMillis) {
      this.millis = new AtomicLong(initialMillis);
    }

    void advanceMillis(long delta) {
      millis.addAndGet(delta);
    }

    @Override
    public ZoneOffset getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public long millis() {
      return millis.get();
    }

    @Override
    public Instant instant() {
      return Instant.ofEpochMilli(millis.get());
    }
  }
}
