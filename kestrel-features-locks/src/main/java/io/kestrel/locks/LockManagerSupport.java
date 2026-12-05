package io.kestrel.locks;

import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/** Package-private validation, polling acquisition, and virtual-thread lease renewal helpers. */
final class LockManagerSupport {

  private LockManagerSupport() {}

  static String requireLockName(String name) {
    if (name == null || name.isBlank()) {
      throw new IllegalArgumentException("lock name must not be null or blank");
    }
    return name.trim();
  }

  static String requireOwnerId(String ownerId) {
    if (ownerId == null || ownerId.isBlank()) {
      throw new IllegalArgumentException("ownerId must not be null or blank");
    }
    return ownerId.trim();
  }

  static Duration requirePositiveDuration(Duration duration, String name) {
    Objects.requireNonNull(duration, name + " must not be null");
    if (duration.isZero() || duration.isNegative() || duration.toMillis() < 1L) {
      throw new IllegalArgumentException(name + " must be >= 1ms");
    }
    return duration;
  }

  static Duration requireNonNegativeDuration(Duration duration, String name) {
    Objects.requireNonNull(duration, name + " must not be null");
    if (duration.isNegative()) {
      throw new IllegalArgumentException(name + " must not be negative");
    }
    return duration;
  }

  static LockLease acquireWithPolling(
      LockManager manager,
      String name,
      Duration lease,
      Duration waitTimeout,
      Clock clock,
      Duration retryInterval) {
    String normalized = requireLockName(name);
    requirePositiveDuration(lease, "lease");
    requireNonNegativeDuration(waitTimeout, "waitTimeout");

    Optional<LockLease> immediate = manager.tryAcquire(normalized, lease);
    if (immediate.isPresent()) {
      return immediate.get();
    }
    if (waitTimeout.isZero()) {
      throw new LockBusyException(normalized, waitTimeout);
    }

    long deadlineMillis = clock.millis() + waitTimeout.toMillis();
    while (clock.millis() < deadlineMillis) {
      long remaining = deadlineMillis - clock.millis();
      long sleepMillis = Math.min(retryInterval.toMillis(), Math.max(1L, remaining));
      try {
        Thread.sleep(sleepMillis);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new LockBusyException(normalized, waitTimeout);
      }
      Optional<LockLease> acquired = manager.tryAcquire(normalized, lease);
      if (acquired.isPresent()) {
        return acquired.get();
      }
    }
    throw new LockBusyException(normalized, waitTimeout);
  }

  static <T> T runWithOptionalAutoRenew(
      LockManager manager,
      LockLease initialLease,
      Duration leaseDuration,
      boolean autoRenew,
      Function<LockLease, T> work) {
    if (!autoRenew) {
      try {
        return work.apply(initialLease);
      } finally {
        manager.release(initialLease);
      }
    }
    AtomicBoolean done = new AtomicBoolean(false);
    long intervalMillis = Math.max(1L, leaseDuration.toMillis() / 3L);
    Thread renewer =
        Thread.ofVirtual()
            .name("kestrel-lock-renew-" + initialLease.name())
            .start(
                () -> {
                  while (!done.get()) {
                    try {
                      Thread.sleep(intervalMillis);
                    } catch (InterruptedException ignored) {
                      break;
                    }
                    if (done.get() || !manager.renew(initialLease, leaseDuration)) {
                      break;
                    }
                  }
                });
    try {
      return work.apply(initialLease);
    } finally {
      done.set(true);
      renewer.interrupt();
      manager.release(initialLease);
    }
  }
}
