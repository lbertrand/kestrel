package io.kestrel.outbox;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import io.kestrel.observability.HealthCheck;
import io.kestrel.observability.HealthResult;

/** {@link HealthCheck} probe reporting {@link OutboxRelay} status and {@link OutboxStats}. */
public final class OutboxHealthCheck implements HealthCheck {

  private static final System.Logger LOGGER = System.getLogger(OutboxHealthCheck.class.getName());

  private final OutboxRelay relay;
  private final long maxDeadLetters;

  private OutboxHealthCheck(OutboxRelay relay, long maxDeadLetters) {
    this.relay = Objects.requireNonNull(relay, "relay must not be null");
    if (maxDeadLetters < 0) {
      throw new IllegalArgumentException("maxDeadLetters must be >= 0");
    }
    this.maxDeadLetters = maxDeadLetters;
  }

  /**
   * Creates an {@link OutboxHealthCheck} allowing dead-lettered events without failing readiness.
   *
   * @param relay Relay to probe.
   * @return Health check probe.
   */
  public static OutboxHealthCheck of(OutboxRelay relay) {
    return new OutboxHealthCheck(relay, Long.MAX_VALUE);
  }

  /**
   * Creates an {@link OutboxHealthCheck} reporting {@code DOWN} when {@code deadLetterCount >
   * maxDeadLetters}.
   *
   * @param relay Relay to probe.
   * @param maxDeadLetters Maximum tolerated dead-lettered events.
   * @return Health check probe.
   */
  public static OutboxHealthCheck of(OutboxRelay relay, long maxDeadLetters) {
    return new OutboxHealthCheck(relay, maxDeadLetters);
  }

  @Override
  public HealthResult check() {
    if (relay.isClosed()) {
      return HealthResult.down(Map.of("tableName", relay.tableName(), "reason", "relay is closed"));
    }
    OutboxStats stats;
    try {
      stats = relay.stats();
    } catch (io.kestrel.jdbc.DatabaseException ex) {
      LOGGER.log(
          System.Logger.Level.WARNING,
          "Outbox health check failed for table " + relay.tableName(),
          ex);
      return HealthResult.down(
          Map.of("tableName", relay.tableName(), "error", "outbox database unavailable"));
    }
    Map<String, Object> details = new LinkedHashMap<>();
    details.put("tableName", relay.tableName());
    details.put("running", relay.isRunning());
    details.put("pendingCount", stats.pendingCount());
    details.put("publishedCount", stats.publishedCount());
    details.put("deadLetterCount", stats.deadLetterCount());
    if (stats.deadLetterCount() > maxDeadLetters) {
      return HealthResult.down(details);
    }
    return HealthResult.up(details);
  }
}
