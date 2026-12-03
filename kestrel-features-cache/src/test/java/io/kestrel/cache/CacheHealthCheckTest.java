package io.kestrel.cache;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import io.kestrel.observability.HealthResult;
import io.kestrel.observability.HealthStatus;

import org.junit.jupiter.api.Test;

class CacheHealthCheckTest {

  @Test
  void reportsUpWithStatsAndDownWhenClosed() {
    Cache<String, String> cache =
        Cache.<String, String>builder("products").maxSize(50).ttl(Duration.ofMinutes(2)).build();
    CacheHealthCheck healthCheck = CacheHealthCheck.of(cache);

    cache.put("p1", "Book");
    cache.getIfPresent("p1");
    cache.getIfPresent("p2");

    HealthResult up = healthCheck.check();
    assertThat(up.status()).isEqualTo(HealthStatus.UP);
    assertThat(up.details())
        .containsEntry("name", "products")
        .containsEntry("size", 1)
        .containsEntry("maxSize", 50)
        .containsEntry("hits", 1L)
        .containsEntry("misses", 1L)
        .containsEntry("hitRate", 0.5d);

    cache.close();
    HealthResult down = healthCheck.check();
    assertThat(down.status()).isEqualTo(HealthStatus.DOWN);
    assertThat(down.details())
        .containsEntry("name", "products")
        .containsEntry("reason", "cache is closed");
  }
}
