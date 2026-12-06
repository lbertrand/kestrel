package io.kestrel.locks;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

import org.jspecify.annotations.Nullable;

/** Package-private validation, polling acquisition, and virtual-thread lease renewal helpers. */
final class LockManagerSupport {

  private static final System.Logger LOGGER = System.getLogger(LockManagerSupport.class.getName());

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

    long deadlineNanos = System.nanoTime() + waitTimeout.toNanos();
    while (true) {
      long remainingNanos = deadlineNanos - System.nanoTime();
      if (remainingNanos <= 0L) {
        break;
      }
      long remainingMillis = Math.max(1L, TimeUnit.NANOSECONDS.toMillis(remainingNanos));
      long sleepMillis = Math.min(retryInterval.toMillis(), remainingMillis);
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
    AtomicBoolean done = new AtomicBoolean(false);
    Thread renewer = autoRenew ? startRenewer(manager, initialLease, leaseDuration, done) : null;
    Throwable primaryFailure = null;
    try {
      return work.apply(initialLease);
    } catch (Throwable failure) {
      primaryFailure = failure;
      throw failure;
    } finally {
      if (renewer != null) {
        stopRenewer(done, renewer);
      }
      releaseWithSuppression(manager, initialLease, primaryFailure);
    }
  }

  private static Thread startRenewer(
      LockManager manager, LockLease initialLease, Duration leaseDuration, AtomicBoolean done) {
    long intervalMillis = Math.max(1L, leaseDuration.toMillis() / 3L);
    return Thread.ofVirtual()
        .name("kestrel-lock-renew-" + initialLease.name())
        .start(
            () -> {
              while (!done.get()) {
                try {
                  Thread.sleep(intervalMillis);
                } catch (InterruptedException ignored) {
                  break;
                }
                if (done.get()) {
                  break;
                }
                try {
                  if (!manager.renew(initialLease, leaseDuration)) {
                    break;
                  }
                } catch (RuntimeException e) {
                  LOGGER.log(
                      System.Logger.Level.WARNING,
                      "Failed to renew lease '" + initialLease.name() + "'; will retry",
                      e);
                }
              }
            });
  }

  private static void stopRenewer(AtomicBoolean done, Thread renewer) {
    done.set(true);
    renewer.interrupt();
    boolean interrupted = false;
    while (true) {
      try {
        renewer.join();
        break;
      } catch (InterruptedException e) {
        interrupted = true;
      }
    }
    if (interrupted) {
      Thread.currentThread().interrupt();
    }
  }

  private static void releaseWithSuppression(
      LockManager manager, LockLease lease, @Nullable Throwable primaryFailure) {
    try {
      manager.release(lease);
    } catch (RuntimeException releaseFailure) {
      if (primaryFailure != null) {
        primaryFailure.addSuppressed(releaseFailure);
      } else {
        throw releaseFailure;
      }
    }
  }
}
