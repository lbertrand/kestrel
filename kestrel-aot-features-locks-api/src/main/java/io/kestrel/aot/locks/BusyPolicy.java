package io.kestrel.aot.locks;

/** Behavior when a {@link DistributedLock} cannot be acquired within {@code waitTimeout}. */
public enum BusyPolicy {
  /** Skip execution without throwing (returns empty {@code Optional} or no-ops {@code void}). */
  SKIP,
  /** Throw {@code LockBusyException} when the lock remains busy after {@code waitTimeout}. */
  THROW
}
