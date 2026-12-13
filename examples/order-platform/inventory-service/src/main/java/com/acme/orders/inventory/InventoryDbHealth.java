package com.acme.orders.inventory;

import io.kestrel.aot.observability.HealthCheck;
import io.kestrel.jdbc.Database;
import io.kestrel.jdbc.DatabaseHealthCheck;
import io.kestrel.observability.HealthResult;

@HealthCheck(name = "inventory-db", type = HealthCheck.Type.READINESS)
public class InventoryDbHealth implements io.kestrel.observability.HealthCheck {

  private final DatabaseHealthCheck delegate;

  public InventoryDbHealth(Database database) {
    this.delegate = DatabaseHealthCheck.of(database);
  }

  @Override
  public HealthResult check() {
    return delegate.check();
  }
}
