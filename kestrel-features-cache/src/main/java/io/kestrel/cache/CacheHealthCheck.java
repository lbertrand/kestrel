package io.kestrel.cache;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import io.kestrel.observability.HealthCheck;
import io.kestrel.observability.HealthResult;

/** {@link HealthCheck} probe reporting {@link Cache} status and {@link CacheStats} metrics. */
public final class CacheHealthCheck implements HealthCheck {

  private final Cache<?, ?> cache;

  private CacheHealthCheck(Cache<?, ?> cache) {
    this.cache = Objects.requireNonNull(cache, "cache must not be null");
  }

  /**
   * Creates a {@link CacheHealthCheck} for {@code cache}.
   *
   * @param cache Cache instance to probe.
   * @return A {@link HealthCheck} reporting cache liveness and statistics.
   */
  public static CacheHealthCheck of(Cache<?, ?> cache) {
    return new CacheHealthCheck(cache);
  }

  @Override
  public HealthResult check() {
    if (cache.isClosed()) {
      return HealthResult.down(Map.of("name", cache.name(), "reason", "cache is closed"));
    }
    CacheStats stats = cache.stats();
    Map<String, Object> details = new LinkedHashMap<>();
    details.put("name", stats.name());
    details.put("size", stats.size());
    details.put("maxSize", stats.maxSize());
    details.put("hits", stats.hits());
    details.put("misses", stats.misses());
    details.put("coalescedMisses", stats.coalescedMisses());
    details.put("evictions", stats.evictions());
    details.put("loadFailures", stats.loadFailures());
    details.put("hitRate", stats.hitRate());
    return HealthResult.up(details);
  }
}
