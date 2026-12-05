package io.kestrel.locks;

import java.time.Instant;
import java.util.Objects;

/**
 * Immutable lease token representing ownership of a distributed lock with a monotonic fencing token
 * and expiration instant.
 *
 * @param name Logical lock name.
 * @param ownerId Unique identifier of the lock holder instance.
 * @param fencingToken Monotonically increasing fencing token preventing split-brain writes.
 * @param expiresAt Instant at which this lease expires if not renewed or released.
 */
public record LockLease(String name, String ownerId, long fencingToken, Instant expiresAt) {

  public LockLease {
    if (name == null || name.isBlank()) {
      throw new IllegalArgumentException("name must not be null or blank");
    }
    if (ownerId == null || ownerId.isBlank()) {
      throw new IllegalArgumentException("ownerId must not be null or blank");
    }
    if (fencingToken <= 0) {
      throw new IllegalArgumentException("fencingToken must be > 0");
    }
    Objects.requireNonNull(expiresAt, "expiresAt must not be null");
    name = name.trim();
    ownerId = ownerId.trim();
  }

  /** Returns {@code true} if this lease is expired at {@code now} (or {@code now >= expiresAt}). */
  public boolean isExpired(Instant now) {
    Objects.requireNonNull(now, "now must not be null");
    return !now.isBefore(expiresAt);
  }
}
