package io.kestrel.idempotency;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

import org.jspecify.annotations.Nullable;

/**
 * Bounded, TTL-expiring, thread-safe in-memory {@link IdempotencyStore} with {@link Clock}
 * injection and zero {@code synchronized} methods.
 */
public final class InMemoryIdempotencyStore implements IdempotencyStore {

  private final int maxEntries;
  private final Clock clock;
  private final ConcurrentHashMap<String, IdempotencyRecord> records = new ConcurrentHashMap<>();
  private final ReentrantLock evictionLock = new ReentrantLock();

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
    if (records.size() >= maxEntries) {
      evictToMax(now, maxEntries - 1);
    }
    AtomicReference<ClaimResult> outcome = new AtomicReference<>();
    records.compute(
        normalizedKey,
        (k, existing) -> {
          if (existing != null && now.isBefore(existing.expiresAt())) {
            if (!existing.requestHash().equals(requestHash)) {
              outcome.set(ClaimResult.hashMismatch());
            } else if (existing.state() == IdempotencyRecord.State.IN_PROGRESS) {
              outcome.set(ClaimResult.inProgress());
            } else {
              outcome.set(ClaimResult.replay(existing));
            }
            return existing;
          }
          outcome.set(ClaimResult.acquired());
          return new IdempotencyRecord(
              normalizedKey,
              requestHash,
              IdempotencyRecord.State.IN_PROGRESS,
              0,
              Map.of(),
              new byte[0],
              now.plus(ttl));
        });
    ClaimResult result = Objects.requireNonNull(outcome.get());
    if (result instanceof ClaimResult.Acquired && records.size() > maxEntries) {
      evictToMax(now, maxEntries);
    }
    return result;
  }

  @Override
  public void complete(
      String key, int status, Map<String, String> headers, byte[] body, Duration ttl) {
    completeInternal(key, null, status, headers, body, ttl);
  }

  @Override
  public void complete(
      String key,
      String requestHash,
      int status,
      Map<String, String> headers,
      byte[] body,
      Duration ttl) {
    Objects.requireNonNull(requestHash, "requestHash must not be null");
    completeInternal(key, requestHash, status, headers, body, ttl);
  }

  private void completeInternal(
      String key,
      @Nullable String expectedHash,
      int status,
      Map<String, String> headers,
      byte[] body,
      Duration ttl) {
    Objects.requireNonNull(key, "key must not be null");
    Objects.requireNonNull(headers, "headers must not be null");
    Objects.requireNonNull(body, "body must not be null");
    validateTtl(ttl);
    String normalizedKey = key.trim();
    Instant now = clock.instant();
    records.computeIfPresent(
        normalizedKey,
        (k, existing) -> {
          if (existing.state() != IdempotencyRecord.State.IN_PROGRESS) {
            return existing;
          }
          if (expectedHash != null && !existing.requestHash().equals(expectedHash)) {
            return existing;
          }
          return new IdempotencyRecord(
              normalizedKey,
              existing.requestHash(),
              IdempotencyRecord.State.COMPLETED,
              status,
              headers,
              body,
              now.plus(ttl));
        });
    if (records.size() > maxEntries) {
      evictToMax(now, maxEntries);
    }
  }

  @Override
  public void abandon(String key) {
    abandonInternal(key, null);
  }

  @Override
  public void abandon(String key, String requestHash) {
    Objects.requireNonNull(requestHash, "requestHash must not be null");
    abandonInternal(key, requestHash);
  }

  private void abandonInternal(String key, @Nullable String expectedHash) {
    Objects.requireNonNull(key, "key must not be null");
    String normalizedKey = key.trim();
    records.computeIfPresent(
        normalizedKey,
        (k, existing) -> {
          if (existing.state() != IdempotencyRecord.State.IN_PROGRESS) {
            return existing;
          }
          if (expectedHash != null && !existing.requestHash().equals(expectedHash)) {
            return existing;
          }
          return null;
        });
  }

  /** Returns the current number of stored idempotency records. */
  public int size() {
    return records.size();
  }

  private static final int EVICTION_SAMPLE_SIZE = 64;
  private static final long SWEEP_COOLDOWN_MILLIS = 1_000L;

  private final java.util.concurrent.atomic.AtomicLong lastFullSweepMillis =
      new java.util.concurrent.atomic.AtomicLong();

  private void evictToMax(Instant now, int targetMax) {
    evictionLock.lock();
    try {
      if (records.size() <= targetMax) {
        return;
      }
      long nowMillis = now.toEpochMilli();
      boolean canFullSweep = nowMillis - lastFullSweepMillis.get() >= SWEEP_COOLDOWN_MILLIS;
      if (canFullSweep) {
        lastFullSweepMillis.set(nowMillis);
        Iterator<Map.Entry<String, IdempotencyRecord>> it = records.entrySet().iterator();
        while (it.hasNext()) {
          if (!now.isBefore(it.next().getValue().expiresAt())) {
            it.remove();
          }
        }
      }
      int evictAttempts = 0;
      while (records.size() > targetMax && evictAttempts < EVICTION_SAMPLE_SIZE) {
        evictAttempts++;
        if (!evictEarliestCompleted(canFullSweep)) {
          break;
        }
      }
    } finally {
      evictionLock.unlock();
    }
  }

  private boolean evictEarliestCompleted(boolean allowFullFallback) {
    String earliestKey = null;
    IdempotencyRecord earliestRecord = null;
    Instant earliest = Instant.MAX;
    int scanned = 0;
    for (Map.Entry<String, IdempotencyRecord> entry : records.entrySet()) {
      IdempotencyRecord record = entry.getValue();
      if (record.state() != IdempotencyRecord.State.IN_PROGRESS
          && record.expiresAt().isBefore(earliest)) {
        earliest = record.expiresAt();
        earliestKey = entry.getKey();
        earliestRecord = record;
      }
      scanned++;
      if (!allowFullFallback && scanned >= EVICTION_SAMPLE_SIZE) {
        break;
      }
    }
    return earliestKey != null
        && earliestRecord != null
        && records.remove(earliestKey, earliestRecord);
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
