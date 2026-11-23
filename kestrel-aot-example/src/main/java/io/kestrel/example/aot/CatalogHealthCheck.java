package io.kestrel.example.aot;

import io.kestrel.aot.observability.HealthCheck;
import io.kestrel.observability.HealthResult;

/** Readiness health check for the AOT example product catalog. */
@HealthCheck(name = "catalog", type = HealthCheck.Type.READINESS)
public class CatalogHealthCheck implements io.kestrel.observability.HealthCheck {

  @Override
  public HealthResult check() {
    return HealthResult.up();
  }
}
