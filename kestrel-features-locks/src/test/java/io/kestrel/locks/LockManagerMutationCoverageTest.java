package io.kestrel.locks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import io.kestrel.jdbc.Database;
import io.kestrel.jdbc.DatabaseConfig;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class LockManagerMutationCoverageTest {

  @Test
  void inMemoryLockManagerHandlesExpiryWrongOwnerAndActiveCount() {
    AtomicLong millis = new AtomicLong(1_000L);
    Clock clock =
        new Clock() {
          @Override
          public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
          }

          @Override
          public Clock withZone(java.time.ZoneId zone) {
            return this;
          }

          @Override
          public Instant instant() {
            return Instant.ofEpochMilli(millis.get());
          }
        };
    InMemoryLockManager mgr1 = InMemoryLockManager.builder().ownerId("o1").clock(clock).build();
    InMemoryLockManager mgr2 = InMemoryLockManager.builder().ownerId("o2").clock(clock).build();

    LockLease l1 = mgr1.tryAcquire("res", Duration.ofMillis(100)).orElseThrow();
    assertThat(mgr1.activeLockCount()).isEqualTo(1L);
    assertThat(mgr1.tryAcquire("res", Duration.ofMillis(100))).isEmpty();

    LockLease wrongOwner = new LockLease("res", "o2", l1.fencingToken(), l1.expiresAt());
    assertThat(mgr1.renew(wrongOwner, Duration.ofMillis(100))).isFalse();
    mgr1.release(wrongOwner);
    assertThat(mgr1.activeLockCount()).isEqualTo(1L);

    millis.addAndGet(100L);
    assertThat(mgr1.activeLockCount()).isZero();
    assertThat(mgr1.renew(l1, Duration.ofMillis(100))).isFalse();

    LockLease l2 = mgr1.tryAcquire("res", Duration.ofMillis(100)).orElseThrow();
    assertThat(l2.fencingToken()).isGreaterThan(l1.fencingToken());
    mgr1.release(l2);
    assertThat(mgr1.tryWithLockVoid("res", Duration.ofMillis(100), () -> {})).isTrue();
    mgr1.withLockVoid("res", Duration.ofMillis(100), Duration.ZERO, () -> {});
    assertThat(mgr2.isHealthy()).isTrue();

    // 256th tryAcquire sweeps expired locks while keeping active ones
    assertThat(mgr1.tryAcquire("stale", Duration.ofMillis(50))).isPresent();
    millis.addAndGet(100L);
    LockLease live = mgr1.tryAcquire("live", Duration.ofSeconds(60)).orElseThrow();
    for (int i = 0; i < 256; i++) {
      LockLease tmp = mgr1.tryAcquire("k-" + i, Duration.ofSeconds(5)).orElseThrow();
      mgr1.release(tmp);
    }
    assertThat(mgr1.activeLockCount()).isEqualTo(1L);
    mgr1.release(live);
  }

  @Test
  void jdbcLockManagerHandlesExpiryWrongTokenAndActiveCount() throws Exception {
    JdbcLockManager mgr;
    try (Database db =
        Database.create(
            DatabaseConfig.builder("jdbc:h2:mem:locks_mut_" + System.nanoTime())
                .username("sa")
                .password("")
                .build())) {
      db.start();
      mgr = JdbcLockManager.builder(db).ownerId("o1").build();
      assertThat(mgr.isHealthy()).isTrue();
      LockLease lease = mgr.tryAcquire("job", Duration.ofSeconds(5)).orElseThrow();
      assertThat(mgr.tryAcquire("job", Duration.ofSeconds(5))).isEmpty();
      assertThat(mgr.activeLockCount()).isEqualTo(1L);
      LockLease stale = new LockLease("job", "o1", lease.fencingToken() + 99, lease.expiresAt());
      assertThat(mgr.renew(stale, Duration.ofSeconds(5))).isFalse();
      mgr.release(stale);
      assertThat(mgr.activeLockCount()).isEqualTo(1L);
      mgr.release(lease);
      assertThat(mgr.activeLockCount()).isZero();
      assertThat(mgr.renew(lease, Duration.ofSeconds(5))).isFalse();

      LockLease shortLease = mgr.tryAcquire("exp-job", Duration.ofMillis(15)).orElseThrow();
      long expDeadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(2);
      Optional<LockLease> takenOverOpt = Optional.empty();
      while (takenOverOpt.isEmpty() && System.nanoTime() < expDeadline) {
        takenOverOpt = mgr.tryAcquire("exp-job", Duration.ofSeconds(5));
        if (takenOverOpt.isEmpty()) {
          Thread.sleep(10);
        }
      }
      LockLease takenOver = takenOverOpt.orElseThrow();
      assertThat(takenOver.fencingToken()).isGreaterThan(shortLease.fencingToken());
      mgr.release(takenOver);

      var ranVoid = new java.util.concurrent.atomic.AtomicBoolean();
      assertThat(mgr.tryWithLockVoid("void-job", Duration.ofSeconds(5), () -> ranVoid.set(true)))
          .isTrue();
      assertThat(ranVoid.get()).isTrue();
      assertThat(mgr.activeLockCount()).isZero();

      LockLease held = mgr.tryAcquire("void-job", Duration.ofSeconds(5)).orElseThrow();
      var ranBusy = new java.util.concurrent.atomic.AtomicBoolean();
      assertThat(mgr.tryWithLockVoid("void-job", Duration.ofSeconds(5), () -> ranBusy.set(true)))
          .isFalse();
      assertThat(ranBusy.get()).isFalse();
      mgr.release(held);

      var ranWithLock = new java.util.concurrent.atomic.AtomicBoolean();
      mgr.withLockVoid(
          "void-job", Duration.ofSeconds(5), Duration.ZERO, () -> ranWithLock.set(true));
      assertThat(ranWithLock.get()).isTrue();
      assertThat(mgr.activeLockCount()).isZero();
    }
    assertThat(mgr.isHealthy()).isFalse();
  }

  @Test
  void pollingAcquiresOnSecondAttemptAndTimesOutAfterRetries() {
    LockLease lease = new LockLease("r", "o", 1L, Instant.now().plusSeconds(5));
    AtomicInteger calls = new AtomicInteger();
    AtomicInteger releases = new AtomicInteger();
    AtomicInteger renews = new AtomicInteger();
    var firstRenew = new java.util.concurrent.CountDownLatch(1);
    LockManager retrying =
        new LockManager() {
          @Override
          public Optional<LockLease> tryAcquire(String name, Duration d) {
            return calls.incrementAndGet() >= 2 ? Optional.of(lease) : Optional.empty();
          }

          @Override
          public LockLease acquire(String name, Duration d, Duration waitTimeout) {
            return LockManagerSupport.acquireWithPolling(
                this, name, d, waitTimeout, Duration.ofMillis(1));
          }

          @Override
          public boolean renew(LockLease l, Duration ext) {
            renews.incrementAndGet();
            firstRenew.countDown();
            return true;
          }

          @Override
          public void release(LockLease l) {
            releases.incrementAndGet();
          }
        };
    assertThat(retrying.acquire("r", Duration.ofSeconds(1), Duration.ofSeconds(2)))
        .isEqualTo(lease);
    assertThat(calls.get()).isGreaterThanOrEqualTo(2);

    var ranTry = new java.util.concurrent.atomic.AtomicBoolean();
    assertThat(retrying.tryWithLockVoid("r", Duration.ofSeconds(1), () -> ranTry.set(true)))
        .isTrue();
    assertThat(ranTry.get()).isTrue();
    var ranWait = new java.util.concurrent.atomic.AtomicBoolean();
    retrying.withLockVoid(
        "r", Duration.ofSeconds(1), Duration.ofSeconds(2), () -> ranWait.set(true));
    assertThat(ranWait.get()).isTrue();
    assertThat(releases.get()).isEqualTo(2);

    LockManagerSupport.runWithOptionalAutoRenew(
        retrying,
        lease,
        Duration.ofMillis(30),
        true,
        activeLease -> {
          try {
            assertThat(firstRenew.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            Thread.sleep(25);
          } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
          }
          return null;
        });
    int renewsDuring = renews.get();
    assertThat(renewsDuring).isBetween(1, 25);
    try {
      Thread.sleep(50);
    } catch (InterruptedException ignored) {
      Thread.currentThread().interrupt();
    }
    assertThat(renews.get()).isEqualTo(renewsDuring);

    var neverCalls = new AtomicInteger();
    LockManager never =
        new LockManager() {
          @Override
          public Optional<LockLease> tryAcquire(String name, Duration d) {
            neverCalls.incrementAndGet();
            return Optional.empty();
          }

          @Override
          public LockLease acquire(String name, Duration d, Duration waitTimeout) {
            return LockManagerSupport.acquireWithPolling(
                this, name, d, waitTimeout, Duration.ofMillis(50));
          }

          @Override
          public boolean renew(LockLease l, Duration ext) {
            return false;
          }

          @Override
          public void release(LockLease l) {}
        };
    long t0 = System.nanoTime();
    assertThatThrownBy(() -> never.acquire("r", Duration.ofSeconds(1), Duration.ofMillis(60)))
        .isInstanceOf(LockBusyException.class);
    long elapsedMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
    assertThat(neverCalls.get()).isBetween(1, 4);
    assertThat(elapsedMs).isGreaterThanOrEqualTo(40L);
    assertThat(never.tryWithLockVoid("r", Duration.ofSeconds(1), () -> {})).isFalse();
  }

  @Test
  void stopRenewerInterruptsBlockedRenewerPreservesInterruptAndJdbcHandlesContention()
      throws Exception {
    var renewEntered = new java.util.concurrent.CountDownLatch(1);
    var renewInterrupted = new java.util.concurrent.CountDownLatch(1);
    LockLease lease = new LockLease("r", "o", 1L, Instant.now().plusSeconds(5));
    LockManager slowRenewer =
        new LockManager() {
          @Override
          public Optional<LockLease> tryAcquire(String name, Duration d) {
            return Optional.of(lease);
          }

          @Override
          public LockLease acquire(String name, Duration d, Duration w) {
            return lease;
          }

          @Override
          public boolean renew(LockLease l, Duration ext) {
            renewEntered.countDown();
            try {
              Thread.sleep(5_000);
            } catch (InterruptedException ex) {
              renewInterrupted.countDown();
              Thread.currentThread().interrupt();
            }
            return true;
          }

          @Override
          public void release(LockLease l) {}
        };
    LockManagerSupport.runWithOptionalAutoRenew(
        slowRenewer,
        lease,
        Duration.ofMillis(10),
        true,
        active -> {
          try {
            assertThat(renewEntered.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
          } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
          }
          Thread.currentThread().interrupt();
          return null;
        });
    assertThat(Thread.interrupted()).isTrue();
    assertThat(renewInterrupted.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
  }

  @Test
  void jdbcHandlesConcurrentLockContentionCleanly() throws Exception {
    try (Database db =
        Database.create(
            DatabaseConfig.builder("jdbc:h2:mem:locks_race_" + System.nanoTime())
                .username("sa")
                .password("")
                .build())) {
      db.start();
      JdbcLockManager mgr = JdbcLockManager.builder(db).ownerId("race").build();
      var gate = new java.util.concurrent.CountDownLatch(1);
      var winners = new AtomicInteger();
      var threads = new java.util.ArrayList<Thread>();
      for (int i = 0; i < 6; i++) {
        threads.add(
            Thread.ofVirtual()
                .start(
                    () -> {
                      try {
                        gate.await();
                        if (mgr.tryAcquire("hot", Duration.ofSeconds(5)).isPresent()) {
                          winners.incrementAndGet();
                        }
                      } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                      }
                    }));
      }
      gate.countDown();
      for (Thread t : threads) {
        t.join(2_000);
      }
      assertThat(winners.get()).isEqualTo(1);
    }
    try (Database db2 =
        Database.create(
            DatabaseConfig.builder("jdbc:h2:mem:locks_notable_" + System.nanoTime())
                .username("sa")
                .password("")
                .build())) {
      db2.start();
      JdbcLockManager noTableMgr =
          JdbcLockManager.builder(db2).ownerId("no-table").autoCreateTable(false).build();
      assertThatThrownBy(() -> noTableMgr.tryAcquire("missing", Duration.ofSeconds(5)))
          .isInstanceOf(io.kestrel.jdbc.DatabaseException.class);
    }
  }
}
