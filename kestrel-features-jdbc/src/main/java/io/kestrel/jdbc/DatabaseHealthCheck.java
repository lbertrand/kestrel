package io.kestrel.jdbc;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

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
    Optional<DatabaseStats> readerStats = database.readerStats();
    if (readerStats.isEmpty()) {
      return HealthResult.up(
          Map.of(
              "pool", database.poolName(),
              "activeConnections", stats.activeConnections(),
              "idleConnections", stats.idleConnections(),
              "totalConnections", stats.totalConnections(),
              "threadsAwaitingConnection", stats.threadsAwaitingConnection()));
    }
    DatabaseStats reader = readerStats.get();
    Map<String, Object> details = new LinkedHashMap<>();
    details.put("pool", database.poolName());
    details.put("activeConnections", stats.activeConnections());
    details.put("idleConnections", stats.idleConnections());
    details.put("totalConnections", stats.totalConnections());
    details.put("threadsAwaitingConnection", stats.threadsAwaitingConnection());
    details.put("readerActiveConnections", reader.activeConnections());
    details.put("readerIdleConnections", reader.idleConnections());
    details.put("readerTotalConnections", reader.totalConnections());
    details.put("readerThreadsAwaitingConnection", reader.threadsAwaitingConnection());
    return HealthResult.up(Map.copyOf(details));
  }
}
