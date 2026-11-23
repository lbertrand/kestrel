package io.kestrel.example.aot;

import java.util.Map;

import io.kestrel.aot.observability.HealthCheck;
import io.kestrel.observability.HealthResult;

/** Readiness health check for the AOT example product catalog with wired {@link ProductStore}. */
@HealthCheck(name = "catalog", type = HealthCheck.Type.READINESS)
public class CatalogHealthCheck implements io.kestrel.observability.HealthCheck {

  private final ProductStore store;

  /** Constructs the health check using the compile-time wired {@link ProductStore}. */
  public CatalogHealthCheck(ProductStore store) {
    this.store = store;
  }

  @Override
  public HealthResult check() {
    return HealthResult.up(Map.of("products", store.count()));
  }
}
