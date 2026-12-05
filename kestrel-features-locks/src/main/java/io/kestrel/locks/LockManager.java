package io.kestrel.locks;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Zero-reflection distributed lease lock manager SPI with virtual-thread-friendly polling,
 * monotonic fencing tokens, and automatic release helpers.
 */
public interface LockManager {

  /** Attempts to acquire {@code name} for {@code lease} without blocking. */
  Optional<LockLease> tryAcquire(String name, Duration lease);

  /**
   * Acquires {@code name} for {@code lease}, polling up to {@code waitTimeout} before throwing
   * {@link LockBusyException}.
   */
  LockLease acquire(String name, Duration lease, Duration waitTimeout);

  /**
   * Renews an active {@code lease} by {@code extension}, returning {@code false} if lost/expired.
   */
  boolean renew(LockLease lease, Duration extension);

  /** Releases {@code lease} if still held by the same owner and fencing token. */
  void release(LockLease lease);

  /** Executes {@code work} while holding {@code name}, releasing the lease in {@code finally}. */
  default <T> T withLock(String name, Duration lease, Duration waitTimeout, Supplier<T> work) {
    Objects.requireNonNull(work, "work must not be null");
    return withLockLease(name, lease, waitTimeout, ignored -> work.get());
  }

  /**
   * Executes {@code work} with the acquired {@link LockLease}, releasing the lease in {@code
   * finally}.
   */
  default <T> T withLockLease(
      String name, Duration lease, Duration waitTimeout, Function<LockLease, T> work) {
    Objects.requireNonNull(work, "work must not be null");
    LockLease acquired = acquire(name, lease, waitTimeout);
    try {
      return work.apply(acquired);
    } finally {
      release(acquired);
    }
  }

  /** Executes a void {@code work} callback while holding {@code name}. */
  default void withLockVoid(String name, Duration lease, Duration waitTimeout, Runnable work) {
    Objects.requireNonNull(work, "work must not be null");
    withLock(
        name,
        lease,
        waitTimeout,
        () -> {
          work.run();
          return Boolean.TRUE;
        });
  }

  /** Attempts to acquire {@code name} without waiting and executes {@code work} if acquired. */
  default <T> Optional<T> tryWithLock(String name, Duration lease, Supplier<T> work) {
    Objects.requireNonNull(work, "work must not be null");
    Optional<LockLease> acquired = tryAcquire(name, lease);
    if (acquired.isEmpty()) {
      return Optional.empty();
    }
    try {
      return Optional.ofNullable(work.get());
    } finally {
      release(acquired.get());
    }
  }

  /** Attempts to acquire {@code name} without waiting and runs {@code work} if acquired. */
  default boolean tryWithLockVoid(String name, Duration lease, Runnable work) {
    Objects.requireNonNull(work, "work must not be null");
    Optional<LockLease> acquired = tryAcquire(name, lease);
    if (acquired.isEmpty()) {
      return false;
    }
    try {
      work.run();
      return true;
    } finally {
      release(acquired.get());
    }
  }

  /** Returns the current number of active non-expired locks tracked by this manager. */
  default long activeLockCount() {
    return 0L;
  }

  /** Returns {@code true} if the backing lock store is healthy and reachable. */
  default boolean isHealthy() {
    return true;
  }
}
