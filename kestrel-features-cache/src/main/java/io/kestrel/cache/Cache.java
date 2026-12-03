package io.kestrel.cache;

import java.time.Clock;
import java.time.Duration;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.ReentrantLock;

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

  private final String name;
  private final int maxSize;
  private final Duration ttl;
  private final long ttlMillis;
  private final Clock clock;
  private final ConcurrentHashMap<K, CacheEntry<V>> entries = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<K, CompletableFuture<V>> inFlight = new ConcurrentHashMap<>();
  private final ReentrantLock evictionLock = new ReentrantLock();
  private final LinkedHashMap<K, Boolean> accessOrder = new LinkedHashMap<>(16, 0.75f, true);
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
      touchLru(key);
      return cached;
    }

    CompletableFuture<V> created = new CompletableFuture<>();
    CompletableFuture<V> existing = inFlight.putIfAbsent(key, created);
    if (existing != null) {
      misses.increment();
      coalescedMisses.increment();
      return awaitFuture(existing);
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
      touchLru(key);
      return Optional.of(cached);
    }
    misses.increment();
    return Optional.empty();
  }

  /**
   * Inserts or updates {@code key} with {@code value}, enforcing {@code maxSize} via LRU eviction.
   *
   * @param key Non-null cache key.
   * @param value Non-null value.
   */
  public void put(K key, V value) {
    Objects.requireNonNull(key, "key must not be null");
    Objects.requireNonNull(value, "value must not be null");
    long expiresAt = clock.millis() + ttlMillis;
    evictionLock.lock();
    try {
      entries.put(key, new CacheEntry<>(value, expiresAt));
      accessOrder.put(key, Boolean.TRUE);
      evictIfNeeded();
    } finally {
      evictionLock.unlock();
    }
  }

  /**
   * Removes any cached entry for {@code key}.
   *
   * @param key Non-null cache key.
   */
  public void invalidate(K key) {
    Objects.requireNonNull(key, "key must not be null");
    evictionLock.lock();
    try {
      entries.remove(key);
      accessOrder.remove(key);
    } finally {
      evictionLock.unlock();
    }
  }

  /** Removes all entries from this cache. */
  public void invalidateAll() {
    evictionLock.lock();
    try {
      entries.clear();
      accessOrder.clear();
    } finally {
      evictionLock.unlock();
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
      removeExpired(key, entry);
      return null;
    }
    return entry.value();
  }

  private void removeExpired(K key, CacheEntry<V> expired) {
    if (entries.remove(key, expired) && evictionLock.tryLock()) {
      try {
        if (!entries.containsKey(key)) {
          accessOrder.remove(key);
        }
      } finally {
        evictionLock.unlock();
      }
    }
  }

  private void touchLru(K key) {
    if (evictionLock.tryLock()) {
      try {
        if (entries.containsKey(key)) {
          accessOrder.get(key);
        }
      } finally {
        evictionLock.unlock();
      }
    }
  }

  private void evictIfNeeded() {
    if (accessOrder.size() <= maxSize) {
      return;
    }
    Iterator<Map.Entry<K, Boolean>> iterator = accessOrder.entrySet().iterator();
    while (accessOrder.size() > maxSize && iterator.hasNext()) {
      K eldestKey = iterator.next().getKey();
      iterator.remove();
      if (entries.remove(eldestKey) != null) {
        evictions.increment();
      }
    }
  }

  private V executeLoad(K key, Callable<V> loader, CompletableFuture<V> created) {
    misses.increment();
    try {
      V doubleChecked = readNonExpired(key);
      if (doubleChecked != null) {
        created.complete(doubleChecked);
        return doubleChecked;
      }
      V loaded = loader.call();
      if (loaded == null) {
        throw new IllegalStateException("Cache loader returned null for key: " + key);
      }
      put(key, loaded);
      created.complete(loaded);
      return loaded;
    } catch (Throwable failure) {
      loadFailures.increment();
      created.completeExceptionally(failure);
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

  private record CacheEntry<V>(V value, long expiresAtMillis) {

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

    /** Sets the entry time-to-live (must be positive, default {@code 5 minutes}). */
    public Builder<K, V> ttl(Duration ttl) {
      Objects.requireNonNull(ttl, "ttl must not be null");
      if (ttl.isZero() || ttl.isNegative()) {
        throw new IllegalArgumentException("ttl must be positive");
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
