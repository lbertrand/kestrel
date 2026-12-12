package io.kestrel.cache;

import java.time.Clock;
import java.time.Duration;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

import io.kestrel.LifecycleComponent;

/**
 * Bounded, zero-reflection TTL/LRU cache with built-in singleflight miss coalescing.
 *
 * <p>Reads are lock-free on the hot path; concurrent virtual-thread misses for the same key
 * coalesce onto a single in-flight {@link CompletableFuture} loader execution without
 * carrier-thread pinning.
 *
 * @param <K> Key type.
 * @param <V> Non-null value type.
 */
public final class Cache<K, V> implements LifecycleComponent, AutoCloseable {

  private static final int EVICTION_SAMPLE_SIZE = 16;

  private final String name;
  private final int maxSize;
  private final Duration ttl;
  private final long ttlMillis;
  private final Clock clock;
  private final ConcurrentHashMap<K, CacheEntry<V>> entries = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<K, InFlightLoad<V>> inFlight = new ConcurrentHashMap<>();
  private final AtomicLong clearEpoch = new AtomicLong();
  private final AtomicLong writeCounter = new AtomicLong();
  private final LongAdder hits = new LongAdder();
  private final LongAdder misses = new LongAdder();
  private final LongAdder coalescedMisses = new LongAdder();
  private final LongAdder evictions = new LongAdder();
  private final LongAdder loadFailures = new LongAdder();
  private final AtomicBoolean closed = new AtomicBoolean();

  private Cache(Builder<K, V> builder) {
    this.name = builder.name;
    this.maxSize = builder.maxSize;
    this.ttl = builder.ttl;
    this.ttlMillis = builder.ttl.toMillis();
    this.clock = builder.clock;
  }

  /**
   * Creates a new {@link Cache} builder with the given non-blank name.
   *
   * @param name Logical cache name.
   * @param <K> Key type.
   * @param <V> Value type.
   * @return A new builder.
   */
  public static <K, V> Builder<K, V> builder(String name) {
    return new Builder<>(name);
  }

  /**
   * Returns the cached value for {@code key}, or coalesces concurrent misses onto a single {@code
   * loader} execution.
   *
   * @param key Non-null cache key.
   * @param loader Non-null value loader invoked at most once per concurrent miss wave.
   * @return Cached or freshly loaded non-null value.
   */
  public V get(K key, Callable<V> loader) {
    Objects.requireNonNull(key, "key must not be null");
    Objects.requireNonNull(loader, "loader must not be null");

    V cached = readNonExpired(key);
    if (cached != null) {
      hits.increment();
      return cached;
    }

    InFlightLoad<V> created = new InFlightLoad<>();
    InFlightLoad<V> existing = inFlight.putIfAbsent(key, created);
    if (existing != null) {
      misses.increment();
      coalescedMisses.increment();
      return awaitFuture(existing.future);
    }
    return executeLoad(key, loader, created);
  }

  /**
   * Returns the cached value for {@code key} if present and not expired.
   *
   * @param key Non-null cache key.
   * @return Present non-expired value, or empty on miss/expiry.
   */
  public Optional<V> getIfPresent(K key) {
    Objects.requireNonNull(key, "key must not be null");
    V cached = readNonExpired(key);
    if (cached != null) {
      hits.increment();
      return Optional.of(cached);
    }
    misses.increment();
    return Optional.empty();
  }

  /**
   * Inserts or updates {@code key} with {@code value}, enforcing {@code maxSize} via sampled LRU
   * eviction.
   *
   * @param key Non-null cache key.
   * @param value Non-null value.
   */
  public void put(K key, V value) {
    Objects.requireNonNull(key, "key must not be null");
    Objects.requireNonNull(value, "value must not be null");
    if (closed.get()) {
      return;
    }
    InFlightLoad<V> load = inFlight.get(key);
    if (load != null) {
      load.invalidate();
    }
    long now = clock.millis();
    maybeSweepExpiredOnWrite(now);
    CacheEntry<V> fresh = new CacheEntry<>(value, now + ttlMillis, System.nanoTime());
    entries.put(key, fresh);
    if (closed.get()) {
      entries.remove(key, fresh);
      return;
    }
    evictIfNeeded();
  }

  /**
   * Removes any cached entry for {@code key} and fences any in-flight load for {@code key}.
   *
   * @param key Non-null cache key.
   */
  public void invalidate(K key) {
    Objects.requireNonNull(key, "key must not be null");
    entries.remove(key);
    InFlightLoad<V> load = inFlight.get(key);
    if (load != null) {
      load.invalidate();
    }
  }

  /** Removes all entries from this cache and fences any in-flight loads. */
  public void invalidateAll() {
    clearEpoch.incrementAndGet();
    entries.clear();
    for (InFlightLoad<V> load : inFlight.values()) {
      load.invalidate();
    }
  }

  /** Returns the cache name. */
  public String name() {
    return name;
  }

  /** Returns the configured maximum number of entries. */
  public int maxSize() {
    return maxSize;
  }

  /** Returns the configured entry time-to-live. */
  public Duration ttl() {
    return ttl;
  }

  /** Returns the approximate current number of cached entries. */
  public int size() {
    return entries.size();
  }

  /** Returns {@code true} if {@link #close()} or {@link #stop(Duration)} has been called. */
  public boolean isClosed() {
    return closed.get();
  }

  /** Returns an immutable {@link CacheStats} snapshot. */
  public CacheStats stats() {
    return new CacheStats(
        name,
        entries.size(),
        maxSize,
        hits.sum(),
        misses.sum(),
        coalescedMisses.sum(),
        evictions.sum(),
        loadFailures.sum());
  }

  @Override
  public void start() {
    // Ready immediately upon construction.
  }

  @Override
  public void stop(Duration timeout) {
    close();
  }

  @Override
  public void close() {
    if (closed.compareAndSet(false, true)) {
      invalidateAll();
    }
  }

  private @org.jspecify.annotations.Nullable V readNonExpired(K key) {
    CacheEntry<V> entry = entries.get(key);
    if (entry == null) {
      return null;
    }
    if (entry.isExpired(clock.millis())) {
      entries.remove(key, entry);
      return null;
    }
    entry.touch(System.nanoTime());
    return entry.value();
  }

  private void maybeSweepExpiredOnWrite(long nowMillis) {
    if ((writeCounter.incrementAndGet() & 0xFFL) == 0L) {
      entries.entrySet().removeIf(entry -> entry.getValue().isExpired(nowMillis));
    }
  }

  private void evictIfNeeded() {
    if (entries.size() <= maxSize) {
      return;
    }
    long now = clock.millis();
    int attempts = 0;
    int maxAttempts = Math.min(maxSize + EVICTION_SAMPLE_SIZE, 64);
    while (entries.size() > maxSize && attempts < maxAttempts) {
      attempts++;
      if (evictOneSampled(now) == EvictOutcome.NOTHING_EVICTABLE) {
        break;
      }
    }
  }

  private EvictOutcome evictOneSampled(long nowMillis) {
    K victimKey = null;
    CacheEntry<V> victimEntry = null;
    long oldestNanos = 0L;
    Iterator<Map.Entry<K, CacheEntry<V>>> it = entries.entrySet().iterator();
    skipRandomPrefix(it);
    int sampled = 0;
    while (it.hasNext() && sampled < EVICTION_SAMPLE_SIZE) {
      Map.Entry<K, CacheEntry<V>> candidate = it.next();
      CacheEntry<V> entry = candidate.getValue();
      if (entry.isExpired(nowMillis)) {
        return entries.remove(candidate.getKey(), entry)
            ? EvictOutcome.EVICTED
            : EvictOutcome.RACE_RETRY;
      }
      if (victimEntry == null || (entry.lastAccessNanos() - oldestNanos) < 0L) {
        oldestNanos = entry.lastAccessNanos();
        victimKey = candidate.getKey();
        victimEntry = entry;
      }
      sampled++;
    }
    if (victimEntry == null || victimKey == null) {
      return EvictOutcome.NOTHING_EVICTABLE;
    }
    if (entries.remove(victimKey, victimEntry)) {
      evictions.increment();
      return EvictOutcome.EVICTED;
    }
    return EvictOutcome.RACE_RETRY;
  }

  private void skipRandomPrefix(Iterator<Map.Entry<K, CacheEntry<V>>> it) {
    int currentSize = entries.size();
    if (currentSize <= EVICTION_SAMPLE_SIZE) {
      return;
    }
    int maxSkip = Math.min(EVICTION_SAMPLE_SIZE, currentSize - EVICTION_SAMPLE_SIZE + 1);
    int skip = ThreadLocalRandom.current().nextInt(maxSkip);
    while (skip > 0 && it.hasNext()) {
      it.next();
      skip--;
    }
  }

  private enum EvictOutcome {
    EVICTED,
    RACE_RETRY,
    NOTHING_EVICTABLE
  }

  private V executeLoad(K key, Callable<V> loader, InFlightLoad<V> created) {
    misses.increment();
    long startEpoch = clearEpoch.get();
    try {
      V doubleChecked = readNonExpired(key);
      if (doubleChecked != null) {
        created.future.complete(doubleChecked);
        return doubleChecked;
      }
      V loaded = loader.call();
      if (loaded == null) {
        throw new IllegalStateException("Cache loader returned null for key: " + key);
      }
      if (!closed.get() && !created.invalidated && clearEpoch.get() == startEpoch) {
        long now = clock.millis();
        maybeSweepExpiredOnWrite(now);
        CacheEntry<V> fresh = new CacheEntry<>(loaded, now + ttlMillis, System.nanoTime());
        entries.put(key, fresh);
        if (closed.get() || created.invalidated || clearEpoch.get() != startEpoch) {
          entries.remove(key, fresh);
        } else {
          evictIfNeeded();
        }
      }
      created.future.complete(loaded);
      return loaded;
    } catch (Throwable failure) {
      loadFailures.increment();
      created.future.completeExceptionally(failure);
      throw wrapFailure(key, failure);
    } finally {
      inFlight.remove(key, created);
    }
  }

  private V awaitFuture(CompletableFuture<V> existing) {
    try {
      return existing.get();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Interrupted while awaiting singleflight cache load", e);
    } catch (ExecutionException e) {
      Throwable cause = e.getCause() != null ? e.getCause() : e;
      if (cause instanceof RuntimeException runtime) {
        throw runtime;
      }
      if (cause instanceof Error error) {
        throw error;
      }
      throw new CacheLoadException("Singleflight cache load failed", cause);
    }
  }

  private RuntimeException wrapFailure(K key, Throwable failure) {
    if (failure instanceof RuntimeException runtime) {
      return runtime;
    }
    if (failure instanceof Error error) {
      throw error;
    }
    return new CacheLoadException("Failed to load cache key: " + key, failure);
  }

  private static final class InFlightLoad<V> {

    final CompletableFuture<V> future = new CompletableFuture<>();
    volatile boolean invalidated;

    void invalidate() {
      this.invalidated = true;
    }
  }

  private static final class CacheEntry<V> {

    private final V value;
    private final long expiresAtMillis;
    private volatile long lastAccessNanos;

    private CacheEntry(V value, long expiresAtMillis, long lastAccessNanos) {
      this.value = value;
      this.expiresAtMillis = expiresAtMillis;
      this.lastAccessNanos = lastAccessNanos;
    }

    V value() {
      return value;
    }

    long lastAccessNanos() {
      return lastAccessNanos;
    }

    void touch(long nanos) {
      this.lastAccessNanos = nanos;
    }

    boolean isExpired(long nowMillis) {
      return nowMillis >= expiresAtMillis;
    }
  }

  /** Fluent builder for {@link Cache}. */
  public static final class Builder<K, V> {

    private final String name;
    private int maxSize = 1000;
    private Duration ttl = Duration.ofMinutes(5);
    private Clock clock = Clock.systemUTC();

    private Builder(String name) {
      if (name == null || name.isBlank()) {
        throw new IllegalArgumentException("Cache name must not be null or blank");
      }
      this.name = name.trim();
    }

    /** Sets the maximum entry capacity ({@code >= 1}, default {@code 1000}). */
    public Builder<K, V> maxSize(int maxSize) {
      if (maxSize < 1) {
        throw new IllegalArgumentException("maxSize must be >= 1");
      }
      this.maxSize = maxSize;
      return this;
    }

    /** Sets the entry time-to-live (must be {@code >= 1ms}, default {@code 5 minutes}). */
    public Builder<K, V> ttl(Duration ttl) {
      Objects.requireNonNull(ttl, "ttl must not be null");
      if (ttl.isZero() || ttl.isNegative() || ttl.toMillis() < 1L) {
        throw new IllegalArgumentException("ttl must be >= 1ms");
      }
      this.ttl = ttl;
      return this;
    }

    /** Sets the {@link Clock} used for TTL expiration (defaults to {@link Clock#systemUTC()}). */
    public Builder<K, V> clock(Clock clock) {
      this.clock = Objects.requireNonNull(clock, "clock must not be null");
      return this;
    }

    /** Builds the configured {@link Cache} instance. */
    public Cache<K, V> build() {
      return new Cache<>(this);
    }
  }
}
