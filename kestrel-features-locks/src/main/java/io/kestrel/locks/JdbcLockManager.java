package io.kestrel.locks;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import io.kestrel.jdbc.Database;
import io.kestrel.jdbc.DatabaseException;
import io.kestrel.jdbc.SqlIdentifiers;

import org.jspecify.annotations.Nullable;

/**
 * JDBC-backed {@link LockManager} coordinating distributed lease locks across replicas via {@link
 * Database}, with atomic expiry takeover and monotonically increasing fencing tokens.
 */
public final class JdbcLockManager implements LockManager {

  /** Default database table name storing distributed lock leases. */
  public static final String DEFAULT_TABLE_NAME = "kestrel_locks";

  private final Database database;
  private final String tableName;
  private final String ownerId;
  private final Clock clock;
  private final Duration retryInterval;
  private final boolean autoRenew;
  private final @Nullable Consumer<LockLease> onLeaseLost;

  private final String selectForUpdateSql;
  private final String insertSql;
  private final String takeoverSql;
  private final String renewSql;
  private final String releaseSql;
  private final String countSql;
  private final String purgeSql;

  private JdbcLockManager(Builder builder) {
    this.database = builder.database;
    this.tableName = validateTableName(builder.tableName);
    this.ownerId = builder.ownerId;
    this.clock = builder.clock;
    this.retryInterval = builder.retryInterval;
    this.autoRenew = builder.autoRenew;
    this.onLeaseLost = builder.onLeaseLost;

    this.selectForUpdateSql =
        "SELECT lock_name, owner_id, fencing_token, expires_at_millis FROM "
            + tableName
            + " WHERE lock_name = ? FOR UPDATE";
    this.insertSql =
        "INSERT INTO "
            + tableName
            + " (lock_name, owner_id, fencing_token, expires_at_millis) VALUES (?, ?, ?, ?)";
    this.takeoverSql =
        "UPDATE "
            + tableName
            + " SET owner_id = ?, fencing_token = ?, expires_at_millis = ? "
            + "WHERE lock_name = ? AND fencing_token = ? AND expires_at_millis <= ?";
    this.renewSql =
        "UPDATE "
            + tableName
            + " SET expires_at_millis = ? "
            + "WHERE lock_name = ? AND owner_id = ? AND fencing_token = ? AND expires_at_millis > ?";
    this.releaseSql =
        "UPDATE "
            + tableName
            + " SET expires_at_millis = 0 "
            + "WHERE lock_name = ? AND owner_id = ? AND fencing_token = ?";
    this.countSql = "SELECT COUNT(*) AS cnt FROM " + tableName + " WHERE expires_at_millis > ?";
    this.purgeSql = "DELETE FROM " + tableName + " WHERE expires_at_millis <= ?";

    if (builder.autoCreateTable) {
      createTable();
    }
  }

  /** Creates a {@link JdbcLockManager} using the default {@code kestrel_locks} table name. */
  public static JdbcLockManager create(Database database) {
    return builder(database).build();
  }

  /** Creates a new {@link JdbcLockManager} builder backed by {@code database}. */
  public static Builder builder(Database database) {
    return new Builder(database);
  }

  @Override
  public Optional<LockLease> tryAcquire(String name, Duration lease) {
    String normalized = LockManagerSupport.requireLockName(name);
    Duration validLease = LockManagerSupport.requirePositiveDuration(lease, "lease");
    long nowMillis = clock.millis();
    long expiresAtMillis = nowMillis + validLease.toMillis();
    try {
      return database.inNewTransaction(
          tx -> {
            Optional<LockLease> existing =
                tx.queryOne(
                    selectForUpdateSql,
                    row ->
                        new LockLease(
                            Objects.requireNonNull(row.getString("lock_name")),
                            Objects.requireNonNull(row.getString("owner_id")),
                            row.getLong("fencing_token"),
                            Instant.ofEpochMilli(row.getLong("expires_at_millis"))),
                    normalized);
            if (existing.isEmpty()) {
              tx.update(insertSql, normalized, ownerId, 1L, expiresAtMillis);
              return Optional.of(
                  new LockLease(normalized, ownerId, 1L, Instant.ofEpochMilli(expiresAtMillis)));
            }
            LockLease current = existing.get();
            if (current.expiresAt().toEpochMilli() > nowMillis) {
              return Optional.empty();
            }
            long nextToken = current.fencingToken() + 1L;
            int updated =
                tx.update(
                    takeoverSql,
                    ownerId,
                    nextToken,
                    expiresAtMillis,
                    normalized,
                    current.fencingToken(),
                    nowMillis);
            if (updated == 0) {
              return Optional.empty();
            }
            return Optional.of(
                new LockLease(
                    normalized, ownerId, nextToken, Instant.ofEpochMilli(expiresAtMillis)));
          });
    } catch (DatabaseException ex) {
      if (isContentionFailure(ex)) {
        return Optional.empty();
      }
      throw ex;
    }
  }

  private static boolean isContentionFailure(DatabaseException ex) {
    String sqlState = ex.sqlState();
    return sqlState != null && (sqlState.startsWith("23") || sqlState.startsWith("40"));
  }

  @Override
  public LockLease acquire(String name, Duration lease, Duration waitTimeout) {
    return LockManagerSupport.acquireWithPolling(this, name, lease, waitTimeout, retryInterval);
  }

  @Override
  public boolean renew(LockLease lease, Duration extension) {
    Objects.requireNonNull(lease, "lease must not be null");
    Duration validExt = LockManagerSupport.requirePositiveDuration(extension, "extension");
    long nowMillis = clock.millis();
    long nextExpiresMillis = nowMillis + validExt.toMillis();
    int updated =
        database.inNewTransaction(
            tx ->
                tx.update(
                    renewSql,
                    nextExpiresMillis,
                    lease.name(),
                    lease.ownerId(),
                    lease.fencingToken(),
                    nowMillis));
    return updated > 0;
  }

  @Override
  public void release(LockLease lease) {
    Objects.requireNonNull(lease, "lease must not be null");
    database.inNewTransaction(
        tx -> tx.update(releaseSql, lease.name(), lease.ownerId(), lease.fencingToken()));
  }

  @Override
  public <T> T withLockLease(
      String name, Duration lease, Duration waitTimeout, Function<LockLease, T> work) {
    Objects.requireNonNull(work, "work must not be null");
    LockLease acquired = acquire(name, lease, waitTimeout);
    return LockManagerSupport.runWithOptionalAutoRenew(
        this, acquired, lease, autoRenew, onLeaseLost, work);
  }

  @Override
  public <T> Optional<T> tryWithLock(String name, Duration lease, Supplier<T> work) {
    Objects.requireNonNull(work, "work must not be null");
    Optional<LockLease> acquired = tryAcquire(name, lease);
    if (acquired.isEmpty()) {
      return Optional.empty();
    }
    return Optional.ofNullable(
        LockManagerSupport.runWithOptionalAutoRenew(
            this, acquired.get(), lease, autoRenew, onLeaseLost, ignored -> work.get()));
  }

  @Override
  public boolean tryWithLockVoid(String name, Duration lease, Runnable work) {
    Objects.requireNonNull(work, "work must not be null");
    Optional<LockLease> acquired = tryAcquire(name, lease);
    if (acquired.isEmpty()) {
      return false;
    }
    LockManagerSupport.runWithOptionalAutoRenew(
        this,
        acquired.get(),
        lease,
        autoRenew,
        onLeaseLost,
        ignored -> {
          work.run();
          return Boolean.TRUE;
        });
    return true;
  }

  @Override
  public long activeLockCount() {
    long nowMillis = clock.millis();
    return database.inNewTransaction(
        tx -> tx.queryOne(countSql, row -> row.getLong("cnt"), nowMillis).orElse(0L));
  }

  /**
   * Deletes expired lock rows older than {@code gracePeriod} relative to the current clock and
   * returns the number of removed rows.
   */
  public int purgeExpired(Duration gracePeriod) {
    Duration validGrace = LockManagerSupport.requireNonNegativeDuration(gracePeriod, "gracePeriod");
    long cutoffMillis = clock.millis() - validGrace.toMillis();
    return database.inNewTransaction(tx -> tx.update(purgeSql, cutoffMillis));
  }

  @Override
  public boolean isHealthy() {
    return database.isHealthy();
  }

  /** Returns the configured lock table name. */
  public String tableName() {
    return tableName;
  }

  private void createTable() {
    try {
      database.inNewTransaction(
          tx -> {
            tx.execute(
                "CREATE TABLE IF NOT EXISTS "
                    + tableName
                    + " ("
                    + "lock_name VARCHAR(255) PRIMARY KEY, "
                    + "owner_id VARCHAR(255) NOT NULL, "
                    + "fencing_token BIGINT NOT NULL, "
                    + "expires_at_millis BIGINT NOT NULL"
                    + ")");
            tx.execute(
                "CREATE INDEX IF NOT EXISTS idx_"
                    + tableName
                    + "_expires_at ON "
                    + tableName
                    + " (expires_at_millis)");
            return Boolean.TRUE;
          });
    } catch (DatabaseException ex) {
      if (!"23505".equals(ex.sqlState())) {
        throw ex;
      }
    }
  }

  private static String validateTableName(String raw) {
    return SqlIdentifiers.validateIdentifier(raw, "tableName");
  }

  /** Fluent builder for {@link JdbcLockManager}. */
  public static final class Builder {

    private final Database database;
    private String tableName = DEFAULT_TABLE_NAME;
    private String ownerId = UUID.randomUUID().toString();
    private Clock clock = Clock.systemUTC();
    private Duration retryInterval = Duration.ofMillis(25);
    private boolean autoCreateTable = true;
    private boolean autoRenew;
    private @Nullable Consumer<LockLease> onLeaseLost;

    private Builder(Database database) {
      this.database = Objects.requireNonNull(database, "database must not be null");
    }

    /** Sets the SQL lock table name (default {@code "kestrel_locks"}). */
    public Builder tableName(String tableName) {
      this.tableName = validateTableName(tableName);
      return this;
    }

    /** Sets the owner identifier attached to acquired leases. */
    public Builder ownerId(String ownerId) {
      this.ownerId = LockManagerSupport.requireOwnerId(ownerId);
      return this;
    }

    /** Sets the {@link Clock} used for lease expiration checks. */
    public Builder clock(Clock clock) {
      this.clock = Objects.requireNonNull(clock, "clock must not be null");
      return this;
    }

    /** Sets the polling interval while waiting for a busy lock (default 25ms). */
    public Builder retryInterval(Duration retryInterval) {
      this.retryInterval =
          LockManagerSupport.requirePositiveDuration(retryInterval, "retryInterval");
      return this;
    }

    /** Enables or disables automatic {@code CREATE TABLE IF NOT EXISTS} on build. */
    public Builder autoCreateTable(boolean autoCreateTable) {
      this.autoCreateTable = autoCreateTable;
      return this;
    }

    /** Enables background virtual-thread lease renewal during {@code withLock*} calls. */
    public Builder autoRenew(boolean autoRenew) {
      this.autoRenew = autoRenew;
      return this;
    }

    /** Registers a callback invoked if background auto-renewal detects a lost/expired lease. */
    public Builder onLeaseLost(Consumer<LockLease> onLeaseLost) {
      this.onLeaseLost = Objects.requireNonNull(onLeaseLost, "onLeaseLost must not be null");
      return this;
    }

    /** Builds the {@link JdbcLockManager}. */
    public JdbcLockManager build() {
      return new JdbcLockManager(this);
    }
  }
}
