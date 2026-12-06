package io.kestrel.locks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;

import io.kestrel.jdbc.Database;
import io.kestrel.jdbc.DatabaseConfig;
import io.kestrel.observability.HealthResult;
import io.kestrel.observability.HealthStatus;

import org.junit.jupiter.api.Test;

class JdbcLockManagerTest {

  private static Database newH2(String name) {
    return Database.create(
        DatabaseConfig.builder("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1")
            .username("sa")
            .password("")
            .build());
  }

  @Test
  void coordinatesLeasesTakeoverRenewalReleaseAndHealthInJdbc() {
    MutableClock clock = new MutableClock(10_000L);
    JdbcLockManager closedManager;
    LockHealthCheck closedHealth;
    try (Database db = newH2("jdbc_locks_main")) {
      JdbcLockManager pod1 =
          JdbcLockManager.builder(db)
              .tableName("custom_locks")
              .ownerId("pod-1")
              .clock(clock)
              .retryInterval(Duration.ofMillis(5))
              .build();
      closedManager = pod1;
      JdbcLockManager pod2 =
          JdbcLockManager.builder(db)
              .tableName("custom_locks")
              .ownerId("pod-2")
              .autoCreateTable(false)
              .clock(clock)
              .retryInterval(Duration.ofMillis(5))
              .build();

      assertThat(pod1.tableName()).isEqualTo("custom_locks");
      assertThat(pod1.isHealthy()).isTrue();
      assertThat(pod1.activeLockCount()).isZero();

      // Pod 1 acquires lock
      LockLease l1 = pod1.tryAcquire("cleanup", Duration.ofMillis(100)).orElseThrow();
      assertThat(l1.fencingToken()).isEqualTo(1L);
      assertThat(pod1.activeLockCount()).isEqualTo(1L);

      // Pod 2 cannot acquire while active
      assertThat(pod2.tryAcquire("cleanup", Duration.ofMillis(100))).isEmpty();

      // Pod 2 cannot renew or release pod 1's lease
      assertThat(
              pod2.renew(
                  new LockLease("cleanup", "pod-2", 1L, l1.expiresAt()), Duration.ofMillis(100)))
          .isFalse();
      pod2.release(new LockLease("cleanup", "pod-2", 1L, l1.expiresAt()));
      assertThat(pod1.activeLockCount()).isEqualTo(1L);

      // Pod 1 renews its lease
      assertThat(pod1.renew(l1, Duration.ofMillis(200))).isTrue();
      clock.advanceMillis(150);
      assertThat(pod2.tryAcquire("cleanup", Duration.ofMillis(50))).isEmpty();

      // After lease expires, Pod 2 takes over with incremented fencing token
      clock.advanceMillis(100);
      assertThat(pod1.activeLockCount()).isZero();
      LockLease l2 = pod2.tryAcquire("cleanup", Duration.ofMillis(100)).orElseThrow();
      assertThat(l2.ownerId()).isEqualTo("pod-2");
      assertThat(l2.fencingToken()).isEqualTo(2L);

      // Stale pod 1 cannot release pod 2's lease
      pod1.release(l1);
      assertThat(pod2.activeLockCount()).isEqualTo(1L);

      // Pod 2 releases cleanly
      pod2.release(l2);
      assertThat(pod2.activeLockCount()).isZero();

      // Reacquiring after release preserves monotonic fencing tokens (does not reset to 1)
      LockLease l3 = pod1.tryAcquire("cleanup", Duration.ofMillis(100)).orElseThrow();
      assertThat(l3.fencingToken()).isEqualTo(3L);
      pod1.release(l3);

      String result = pod1.withLock("billing", Duration.ofSeconds(1), Duration.ZERO, () -> "ok");
      assertThat(result).isEqualTo("ok");
      assertThat(pod1.activeLockCount()).isZero();

      LockHealthCheck health = LockHealthCheck.of(pod1);
      closedHealth = health;
      assertThat(health.check().status()).isEqualTo(HealthStatus.UP);
    }
    assertThat(closedManager.isHealthy()).isFalse();
    HealthResult down = closedHealth.check();
    assertThat(down.status()).isEqualTo(HealthStatus.DOWN);
  }

  @Test
  void rejectsInvalidTableNameAndSupportsDefaultCreate() {
    try (Database db = newH2("jdbc_locks_val")) {
      JdbcLockManager manager = JdbcLockManager.create(db);
      assertThat(manager.tableName()).isEqualTo(JdbcLockManager.DEFAULT_TABLE_NAME);

      assertThatThrownBy(() -> JdbcLockManager.builder(db).tableName(" "))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> JdbcLockManager.builder(db).tableName("bad-table!"))
          .isInstanceOf(IllegalArgumentException.class);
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
