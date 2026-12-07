package io.kestrel.locks;

import java.util.Map;
import java.util.Objects;

import io.kestrel.observability.HealthCheck;
import io.kestrel.observability.HealthResult;

/** {@link HealthCheck} probe reporting {@link LockManager} liveness and active lock count. */
public final class LockHealthCheck implements HealthCheck {

  private static final System.Logger LOGGER = System.getLogger(LockHealthCheck.class.getName());

  private final LockManager lockManager;

  private LockHealthCheck(LockManager lockManager) {
    this.lockManager = Objects.requireNonNull(lockManager, "lockManager must not be null");
  }

  /** Creates a {@link LockHealthCheck} for {@code lockManager}. */
  public static LockHealthCheck of(LockManager lockManager) {
    return new LockHealthCheck(lockManager);
  }

  @Override
  public HealthResult check() {
    try {
      if (!lockManager.isHealthy()) {
        return HealthResult.down(Map.of("reason", "lock manager unhealthy"));
      }
      return HealthResult.up(Map.of("activeLockCount", lockManager.activeLockCount()));
    } catch (RuntimeException ex) {
      LOGGER.log(System.Logger.Level.WARNING, "Lock health check failed", ex);
      return HealthResult.down(Map.of("reason", "lock manager check failed"));
    }
  }
}
