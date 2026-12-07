package io.kestrel.locks;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import io.kestrel.jdbc.Database;
import io.kestrel.jdbc.DatabaseConfig;
import io.kestrel.jdbc.DatabaseException;
import io.kestrel.observability.HealthStatus;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class Phase47LocksHardeningTest {

  private static final class MutableClock extends Clock {
    private final AtomicLong millis = new AtomicLong(1_000_000L);

    void advance(Duration d) {
      millis.addAndGet(d.toMillis());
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
      return Instant.ofEpochMilli(millis.get());
    }
  }

  @Test
  void jdbcLockDoesNotJoinOrPoisonOuterAmbientTransactionAndPurgesExpired() {
    MutableClock clock = new MutableClock();
    DatabaseConfig config =
        DatabaseConfig.builder("jdbc:h2:mem:p47_locks_tx;DB_CLOSE_DELAY=-1")
            .username("sa")
            .password("")
            .build();
    try (Database db = Database.create(config)) {
      db.execute("CREATE TABLE orders (id INT PRIMARY KEY)");
      JdbcLockManager mgr1 = JdbcLockManager.builder(db).ownerId("pod-1").clock(clock).build();
      JdbcLockManager mgr2 = JdbcLockManager.builder(db).ownerId("pod-2").clock(clock).build();

      // Acquire lock on pod-1 outside tx, then inside an outer tx tryAcquire on pod-2 (busy)
      // and ensure outer tx still commits normally.
      LockLease held = mgr1.tryAcquire("job-1", Duration.ofSeconds(30)).orElseThrow();
      db.inTransactionVoid(
          tx -> {
            assertThat(mgr2.tryAcquire("job-1", Duration.ofSeconds(30))).isEmpty();
            tx.update("INSERT INTO orders (id) VALUES (?)", 42);
          });
      assertThat(db.queryOne("SELECT id FROM orders WHERE id = ?", r -> r.getInt("id"), 42))
          .hasValue(42);
      mgr1.release(held);

      // Even if an outer ambient tx rolls back, lock acquisition inside it persists independently
      db.inTransaction(
          tx -> {
            assertThat(mgr1.tryAcquire("job-independent", Duration.ofSeconds(10))).isPresent();
            tx.setRollbackOnly();
            return null;
          });
      assertThat(mgr1.activeLockCount()).isEqualTo(1L);

      clock.advance(Duration.ofSeconds(20));
      assertThat(mgr1.purgeExpired(Duration.ofSeconds(5))).isGreaterThanOrEqualTo(1);
    }
  }

  @Test
  void tryWithLockWiresAutoRenewAndNotifiesOnLeaseLost() throws Exception {
    InMemoryLockManager mem =
        InMemoryLockManager.builder().autoRenew(true).onLeaseLost(lease -> {}).build();
    assertThat(
            mem.tryWithLock(
                "m-lock",
                Duration.ofMillis(60),
                () -> {
                  try {
                    Thread.sleep(100);
                  } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                  }
                  return "ok";
                }))
        .contains("ok");
    assertThat(mem.tryWithLockVoid("m-void", Duration.ofMillis(60), () -> {})).isTrue();
    LockLease memHeld = mem.tryAcquire("m-busy", Duration.ofSeconds(10)).orElseThrow();
    assertThat(mem.tryWithLock("m-busy", Duration.ofSeconds(1), () -> "nope")).isEmpty();
    assertThat(mem.tryWithLockVoid("m-busy", Duration.ofSeconds(1), () -> {})).isFalse();
    mem.release(memHeld);

    DatabaseConfig config =
        DatabaseConfig.builder("jdbc:h2:mem:p47_locks_renew;DB_CLOSE_DELAY=-1")
            .username("sa")
            .password("")
            .build();
    try (Database db = Database.create(config)) {
      JdbcLockManager jdbc =
          JdbcLockManager.builder(db).autoRenew(true).onLeaseLost(lease -> {}).build();
      assertThat(
              jdbc.tryWithLock(
                  "j-lock",
                  Duration.ofMillis(90),
                  () -> {
                    try {
                      Thread.sleep(120);
                    } catch (InterruptedException ignored) {
                      Thread.currentThread().interrupt();
                    }
                    return "jdbc-ok";
                  }))
          .contains("jdbc-ok");
      assertThat(jdbc.tryWithLockVoid("j-void", Duration.ofMillis(60), () -> {})).isTrue();
      LockLease jdbcHeld = jdbc.tryAcquire("j-busy", Duration.ofSeconds(10)).orElseThrow();
      assertThat(jdbc.tryWithLock("j-busy", Duration.ofSeconds(1), () -> "nope")).isEmpty();
      assertThat(jdbc.tryWithLockVoid("j-busy", Duration.ofSeconds(1), () -> {})).isFalse();
      jdbc.release(jdbcHeld);
    }

    // onLeaseLost notification when renew returns false
    AtomicReference<LockLease> lostRef = new AtomicReference<>();
    CountDownLatch lostLatch = new CountDownLatch(1);
    LockLease fakeLease = new LockLease("lost-lock", "owner-1", 1L, Instant.now().plusSeconds(5));
    AtomicInteger renewCalls = new AtomicInteger();
    LockManager failingRenewManager =
        new LockManager() {
          @Override
          public Optional<LockLease> tryAcquire(String name, Duration lease) {
            return Optional.of(fakeLease);
          }

          @Override
          public LockLease acquire(String name, Duration lease, Duration waitTimeout) {
            return fakeLease;
          }

          @Override
          public boolean renew(LockLease lease, Duration extension) {
            renewCalls.incrementAndGet();
            return false;
          }

          @Override
          public void release(LockLease lease) {}
        };
    LockManagerSupport.runWithOptionalAutoRenew(
        failingRenewManager,
        fakeLease,
        Duration.ofMillis(30),
        true,
        lease -> {
          lostRef.set(lease);
          lostLatch.countDown();
        },
        lease -> {
          try {
            lostLatch.await(2, TimeUnit.SECONDS);
          } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
          }
          return "done";
        });
    assertThat(renewCalls.get()).isGreaterThanOrEqualTo(1);
    assertThat(lostRef.get()).isEqualTo(fakeLease);
  }

  @Test
  void lockHealthCheckReportsDownWhenActiveLockCountThrows() {
    LockManager broken =
        new LockManager() {
          @Override
          public Optional<LockLease> tryAcquire(String name, Duration lease) {
            return Optional.empty();
          }

          @Override
          public LockLease acquire(String name, Duration lease, Duration waitTimeout) {
            throw new LockBusyException(name, waitTimeout);
          }

          @Override
          public boolean renew(LockLease lease, Duration extension) {
            return false;
          }

          @Override
          public void release(LockLease lease) {}

          @Override
          public long activeLockCount() {
            throw new DatabaseException("boom");
          }
        };
    var result = LockHealthCheck.of(broken).check();
    assertThat(result.status()).isEqualTo(HealthStatus.DOWN);
    assertThat(result.details()).containsEntry("reason", "lock manager check failed");
  }

  @Test
  void coversLockManagerDefaultsAndRenewerEdgeCases() {
    LockManager minimal =
        new LockManager() {
          private boolean held;

          @Override
          public Optional<LockLease> tryAcquire(String name, Duration lease) {
            if (held) {
              return Optional.empty();
            }
            held = true;
            return Optional.of(new LockLease(name, "owner", 1L, Instant.now().plus(lease)));
          }

          @Override
          public LockLease acquire(String name, Duration lease, Duration waitTimeout) {
            return tryAcquire(name, lease)
                .orElseThrow(() -> new LockBusyException(name, waitTimeout));
          }

          @Override
          public boolean renew(LockLease lease, Duration extension) {
            return false;
          }

          @Override
          public void release(LockLease lease) {
            held = false;
          }
        };
    assertThat(minimal.activeLockCount()).isZero();
    assertThat(minimal.isHealthy()).isTrue();
    assertThat(minimal.tryWithLockVoid("k", Duration.ofSeconds(1), () -> {})).isTrue();
    minimal.tryAcquire("k", Duration.ofSeconds(1));
    assertThat(minimal.tryWithLockVoid("k", Duration.ofSeconds(1), () -> {})).isFalse();

    LockManager failingReleaseAndRenew =
        new LockManager() {
          private int renewCalls;

          @Override
          public Optional<LockLease> tryAcquire(String name, Duration lease) {
            return Optional.of(new LockLease(name, "owner", 1L, Instant.now().plus(lease)));
          }

          @Override
          public LockLease acquire(String name, Duration lease, Duration waitTimeout) {
            return tryAcquire(name, lease).orElseThrow();
          }

          @Override
          public boolean renew(LockLease lease, Duration extension) {
            if (renewCalls++ == 0) {
              throw new IllegalStateException("transient renew error");
            }
            return false;
          }

          @Override
          public void release(LockLease lease) {
            throw new IllegalStateException("release failed");
          }
        };

    var lease = failingReleaseAndRenew.tryAcquire("r", Duration.ofMillis(30)).orElseThrow();
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () ->
                LockManagerSupport.runWithOptionalAutoRenew(
                    failingReleaseAndRenew,
                    lease,
                    Duration.ofMillis(30),
                    true,
                    l -> {
                      throw new IllegalStateException("callback failed");
                    },
                    l -> {
                      try {
                        Thread.sleep(60);
                      } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                      }
                      throw new IllegalArgumentException("work failed");
                    }))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("work failed")
        .hasSuppressedException(new IllegalStateException("release failed"));
  }
}
