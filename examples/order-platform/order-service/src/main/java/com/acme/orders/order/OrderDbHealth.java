package com.acme.orders.order;

import io.kestrel.aot.observability.HealthCheck;
import io.kestrel.jdbc.Database;
import io.kestrel.jdbc.DatabaseHealthCheck;
import io.kestrel.observability.HealthResult;

@HealthCheck(name = "order-db", type = HealthCheck.Type.READINESS)
public class OrderDbHealth implements io.kestrel.observability.HealthCheck {

  private final DatabaseHealthCheck delegate;

  public OrderDbHealth(Database database) {
    this.delegate = DatabaseHealthCheck.of(database);
  }

  @Override
  public HealthResult check() {
    return delegate.check();
  }
}
