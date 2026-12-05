package io.kestrel.locks;

import java.time.Duration;
import java.util.Objects;

/** Exception thrown when a distributed lock cannot be acquired within its wait timeout. */
public final class LockBusyException extends RuntimeException {

  private final String lockName;
  private final Duration waitTimeout;

  /**
   * Creates a {@link LockBusyException}.
   *
   * @param lockName Logical lock name.
   * @param waitTimeout Configured wait timeout.
   */
  public LockBusyException(String lockName, Duration waitTimeout) {
    super(
        "Lock '"
            + Objects.requireNonNull(lockName, "lockName must not be null")
            + "' is busy after waiting "
            + Objects.requireNonNull(waitTimeout, "waitTimeout must not be null"));
    this.lockName = lockName;
    this.waitTimeout = waitTimeout;
  }

  /** Returns the logical lock name that could not be acquired. */
  public String lockName() {
    return lockName;
  }

  /** Returns the wait timeout that elapsed. */
  public Duration waitTimeout() {
    return waitTimeout;
  }
}
