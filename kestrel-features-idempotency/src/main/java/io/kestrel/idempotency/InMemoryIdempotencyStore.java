package io.kestrel.idempotency;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Bounded, TTL-expiring, thread-safe in-memory {@link IdempotencyStore} with {@link Clock}
 * injection and zero {@code synchronized} methods.
 */
public final class InMemoryIdempotencyStore implements IdempotencyStore {

  private final int maxEntries;
  private final Clock clock;
  private final ConcurrentHashMap<String, IdempotencyRecord> records = new ConcurrentHashMap<>();
  private final ReentrantLock lock = new ReentrantLock();

  private InMemoryIdempotencyStore(Builder builder) {
    this.maxEntries = builder.maxEntries;
    this.clock = builder.clock;
  }

  /**
   * Creates a new {@link InMemoryIdempotencyStore} builder.
   *
   * @return A new builder.
   */
  public static Builder builder() {
    return new Builder();
  }

  @Override
  public ClaimResult claim(String key, String requestHash, Duration ttl) {
    Objects.requireNonNull(key, "key must not be null");
    Objects.requireNonNull(requestHash, "requestHash must not be null");
    validateTtl(ttl);
    String normalizedKey = key.trim();
    if (normalizedKey.isEmpty()) {
      throw new IllegalArgumentException("key must not be blank");
    }

    Instant now = clock.instant();
    lock.lock();
    try {
      IdempotencyRecord existing = records.get(normalizedKey);
      if (existing != null) {
        if (!now.isBefore(existing.expiresAt())) {
          records.remove(normalizedKey);
        } else if (!existing.requestHash().equals(requestHash)) {
          return ClaimResult.hashMismatch();
        } else if (existing.state() == IdempotencyRecord.State.IN_PROGRESS) {
          return ClaimResult.inProgress();
        } else {
          return ClaimResult.replay(existing);
        }
      }
      if (records.size() >= maxEntries) {
        evictIfNeeded(now);
      }
      IdempotencyRecord inProgress =
          new IdempotencyRecord(
              normalizedKey,
              requestHash,
              IdempotencyRecord.State.IN_PROGRESS,
              0,
              Map.of(),
              new byte[0],
              now.plus(ttl));
      records.put(normalizedKey, inProgress);
      return ClaimResult.acquired();
    } finally {
      lock.unlock();
    }
  }

  @Override
  public void complete(
      String key, int status, Map<String, String> headers, byte[] body, Duration ttl) {
    Objects.requireNonNull(key, "key must not be null");
    Objects.requireNonNull(headers, "headers must not be null");
    Objects.requireNonNull(body, "body must not be null");
    validateTtl(ttl);
    String normalizedKey = key.trim();
    Instant now = clock.instant();
    lock.lock();
    try {
      IdempotencyRecord existing = records.get(normalizedKey);
      if (existing == null) {
        return;
      }
      IdempotencyRecord completed =
          new IdempotencyRecord(
              normalizedKey,
              existing.requestHash(),
              IdempotencyRecord.State.COMPLETED,
              status,
              headers,
              body,
              now.plus(ttl));
      records.put(normalizedKey, completed);
    } finally {
      lock.unlock();
    }
  }

  @Override
  public void abandon(String key) {
    Objects.requireNonNull(key, "key must not be null");
    String normalizedKey = key.trim();
    lock.lock();
    try {
      IdempotencyRecord existing = records.get(normalizedKey);
      if (existing != null && existing.state() == IdempotencyRecord.State.IN_PROGRESS) {
        records.remove(normalizedKey);
      }
    } finally {
      lock.unlock();
    }
  }

  /** Returns the current number of stored idempotency records. */
  public int size() {
    return records.size();
  }

  private void evictIfNeeded(Instant now) {
    Iterator<Map.Entry<String, IdempotencyRecord>> it = records.entrySet().iterator();
    while (it.hasNext()) {
      if (!now.isBefore(it.next().getValue().expiresAt())) {
        it.remove();
      }
    }
    while (records.size() >= maxEntries) {
      String earliestKey = findEarliestExpiringKey();
      if (earliestKey == null) {
        break;
      }
      records.remove(earliestKey);
    }
  }

  private @org.jspecify.annotations.Nullable String findEarliestExpiringKey() {
    String earliestKey = null;
    Instant earliest = Instant.MAX;
    for (Map.Entry<String, IdempotencyRecord> entry : records.entrySet()) {
      if (entry.getValue().expiresAt().isBefore(earliest)) {
        earliest = entry.getValue().expiresAt();
        earliestKey = entry.getKey();
      }
    }
    return earliestKey;
  }

  private static void validateTtl(Duration ttl) {
    Objects.requireNonNull(ttl, "ttl must not be null");
    if (ttl.isZero() || ttl.isNegative() || ttl.toMillis() < 1L) {
      throw new IllegalArgumentException("ttl must be >= 1ms");
    }
  }

  /** Fluent builder for {@link InMemoryIdempotencyStore}. */
  public static final class Builder {

    private int maxEntries = 10_000;
    private Clock clock = Clock.systemUTC();

    private Builder() {}

    /** Sets the maximum number of tracked keys ({@code >= 1}, default {@code 10_000}). */
    public Builder maxEntries(int maxEntries) {
      if (maxEntries < 1) {
        throw new IllegalArgumentException("maxEntries must be >= 1");
      }
      this.maxEntries = maxEntries;
      return this;
    }

    /** Sets the {@link Clock} used for TTL expiration. */
    public Builder clock(Clock clock) {
      this.clock = Objects.requireNonNull(clock, "clock must not be null");
      return this;
    }

    /** Builds the configured {@link InMemoryIdempotencyStore}. */
    public InMemoryIdempotencyStore build() {
      return new InMemoryIdempotencyStore(this);
    }
  }
}
