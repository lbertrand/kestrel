package io.kestrel.example.aot;

import io.kestrel.aot.observability.HealthCheck;
import io.kestrel.jdbc.Database;
import io.kestrel.jdbc.DatabaseHealthCheck;
import io.kestrel.observability.HealthResult;

/** Readiness health check for the AOT example H2 {@link Database} pool. */
@HealthCheck(name = "database", type = HealthCheck.Type.READINESS)
public class DatabaseReadinessCheck implements io.kestrel.observability.HealthCheck {

  private final DatabaseHealthCheck delegate;

  /** Constructs the health check with the compile-time wired {@link Database}. */
  public DatabaseReadinessCheck(Database database) {
    this.delegate = DatabaseHealthCheck.of(database);
  }

  @Override
  public HealthResult check() {
    return delegate.check();
  }
}
