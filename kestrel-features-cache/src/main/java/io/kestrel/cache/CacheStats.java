package io.kestrel.cache;

/**
 * Immutable snapshot of {@link Cache} occupancy and hit/miss/singleflight counters.
 *
 * @param name Cache name.
 * @param size Current number of entries in the cache.
 * @param maxSize Configured maximum entry capacity.
 * @param hits Total cache hit count.
 * @param misses Total cache miss count (including coalesced misses).
 * @param coalescedMisses Misses that awaited an already in-flight singleflight loader.
 * @param evictions Entries evicted due to {@code maxSize} capacity enforcement.
 * @param loadFailures Loader invocations that failed with an exception or returned {@code null}.
 */
public record CacheStats(
    String name,
    int size,
    int maxSize,
    long hits,
    long misses,
    long coalescedMisses,
    long evictions,
    long loadFailures) {

  public CacheStats {
    if (name == null || name.isBlank()) {
      throw new IllegalArgumentException("Cache name must not be null or blank");
    }
    if (size < 0) {
      throw new IllegalArgumentException("size must be >= 0");
    }
    if (maxSize < 1) {
      throw new IllegalArgumentException("maxSize must be >= 1");
    }
    if (hits < 0 || misses < 0 || coalescedMisses < 0 || evictions < 0 || loadFailures < 0) {
      throw new IllegalArgumentException("Cache stat counters must be >= 0");
    }
    name = name.trim();
  }

  /**
   * Computes the ratio of hits to total lookups ({@code hits + misses}).
   *
   * @return Hit rate in {@code [0.0, 1.0]}, or {@code 0.0} if no lookups have occurred.
   */
  public double hitRate() {
    long total = hits + misses;
    return total == 0L ? 0.0d : (double) hits / (double) total;
  }
}
