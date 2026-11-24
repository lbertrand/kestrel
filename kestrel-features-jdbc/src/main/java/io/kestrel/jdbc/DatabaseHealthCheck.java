package io.kestrel.jdbc;

import java.util.Map;
import java.util.Objects;

import io.kestrel.observability.HealthCheck;
import io.kestrel.observability.HealthResult;

/** {@link HealthCheck} probe reporting {@link Database} connectivity and pool utilization. */
public final class DatabaseHealthCheck implements HealthCheck {

  private final Database database;

  private DatabaseHealthCheck(Database database) {
    this.database = Objects.requireNonNull(database, "database must not be null");
  }

  /**
   * Creates a {@link DatabaseHealthCheck} for the given {@link Database}.
   *
   * @param database Database instance to probe.
   * @return A {@link HealthCheck} reporting database liveness and pool stats.
   */
  public static DatabaseHealthCheck of(Database database) {
    return new DatabaseHealthCheck(database);
  }

  @Override
  public HealthResult check() {
    if (database.isClosed()) {
      return HealthResult.down(Map.of("pool", database.poolName(), "reason", "pool is closed"));
    }
    if (!database.isHealthy()) {
      return HealthResult.down(
          Map.of("pool", database.poolName(), "reason", "connection validation failed"));
    }
    DatabaseStats stats = database.stats();
    return HealthResult.up(
        Map.of(
            "pool", database.poolName(),
            "activeConnections", stats.activeConnections(),
            "idleConnections", stats.idleConnections(),
            "totalConnections", stats.totalConnections(),
            "threadsAwaitingConnection", stats.threadsAwaitingConnection()));
  }
}
