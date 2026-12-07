package io.kestrel.outbox;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

import io.kestrel.LifecycleComponent;
import io.kestrel.jdbc.Database;
import io.kestrel.jdbc.DatabaseException;
import io.kestrel.scheduling.OverlapPolicy;
import io.kestrel.scheduling.Scheduler;

/**
 * Virtual-thread background relay polling pending {@link OutboxEvent}s in short transactions,
 * dispatching them via {@link OutboxDispatcher}, applying exponential backoff on failures, and
 * moving exhausted events to {@link OutboxEvent.Status#DEAD_LETTER}.
 */
public final class OutboxRelay implements LifecycleComponent, AutoCloseable {

  private static final System.Logger LOGGER = System.getLogger(OutboxRelay.class.getName());
  private static final Duration DEFAULT_CLOSE_TIMEOUT = Duration.ofSeconds(5);

  private final Database database;
  private final OutboxDispatcher dispatcher;
  private final String tableName;
  private final int batchSize;
  private final int maxAttempts;
  private final Duration initialBackoff;
  private final Duration maxBackoff;
  private final Duration claimLease;
  private final Clock clock;
  private final AtomicBoolean skipLockedSupported;
  private final ReentrantLock probeLock = new ReentrantLock();
  private final AtomicBoolean skipLockedProbed;
  private final Scheduler scheduler;
  private final AtomicBoolean closed = new AtomicBoolean();
  private final AtomicBoolean running = new AtomicBoolean();

  private final String claimSkipLockedSql;
  private final String claimForUpdateSql;
  private final String leaseSql;
  private final String releaseUnprocessedSql;
  private final String markPublishedSql;
  private final String markRetrySql;
  private final String markDeadLetterSql;
  private final String statsSql;

  private OutboxRelay(Builder builder) {
    this.database = builder.database;
    this.dispatcher = builder.dispatcher;
    this.tableName = OutboxSchema.validateTableName(builder.tableName);
    this.batchSize = builder.batchSize;
    this.maxAttempts = builder.maxAttempts;
    this.initialBackoff = builder.initialBackoff;
    this.maxBackoff = builder.maxBackoff;
    this.claimLease = builder.claimLease;
    this.clock = builder.clock;
    this.skipLockedSupported = new AtomicBoolean(builder.skipLocked);
    this.skipLockedProbed = new AtomicBoolean(!builder.skipLocked);

    if (builder.autoCreateTable) {
      OutboxSchema.createTable(database, tableName);
    }

    String baseSelect =
        "SELECT "
            + OutboxSchema.SELECT_COLUMNS
            + " FROM "
            + tableName
            + " WHERE status = ? AND next_attempt_at_millis <= ? "
            + "ORDER BY id ASC LIMIT ?";
    this.claimSkipLockedSql = baseSelect + " FOR UPDATE SKIP LOCKED";
    this.claimForUpdateSql = baseSelect + " FOR UPDATE";
    this.leaseSql =
        "UPDATE " + tableName + " SET next_attempt_at_millis = ? WHERE id = ? AND status = ?";
    this.releaseUnprocessedSql =
        "UPDATE "
            + tableName
            + " SET next_attempt_at_millis = ? "
            + "WHERE id = ? AND status = ? AND next_attempt_at_millis = ?";
    this.markPublishedSql =
        "UPDATE "
            + tableName
            + " SET status = ?, last_error = NULL "
            + "WHERE id = ? AND status = ? AND next_attempt_at_millis = ?";
    this.markRetrySql =
        "UPDATE "
            + tableName
            + " SET attempts = ?, next_attempt_at_millis = ?, last_error = ? "
            + "WHERE id = ? AND status = ? AND next_attempt_at_millis = ?";
    this.markDeadLetterSql =
        "UPDATE "
            + tableName
            + " SET status = ?, attempts = ?, last_error = ? "
            + "WHERE id = ? AND status = ? AND next_attempt_at_millis = ?";
    this.statsSql = "SELECT status, COUNT(*) AS cnt FROM " + tableName + " GROUP BY status";

    this.scheduler =
        Scheduler.builder()
            .clock(clock)
            .task(
                "outbox-relay-" + tableName,
                task ->
                    task.fixedDelay(builder.pollInterval)
                        .overlap(OverlapPolicy.SKIP_IF_RUNNING)
                        .run(this::pollSafely))
            .build();
  }

  /**
   * Creates a new {@link OutboxRelay} builder.
   *
   * @param database Backing {@link Database}.
   * @param dispatcher Event delivery callback.
   * @return A new builder.
   */
  public static Builder builder(Database database, OutboxDispatcher dispatcher) {
    return new Builder(database, dispatcher);
  }

  /**
   * Claims up to {@code batchSize} due pending events in a short transaction and dispatches each
   * outside the transaction.
   *
   * @return Number of claimed events processed in this batch.
   */
  public int pollOnce() {
    if (closed.get()) {
      return 0;
    }
    long nowMillis = clock.millis();
    long leaseUntilMillis = nowMillis + claimLease.toMillis();
    probeSkipLockedOnce();
    List<OutboxEvent> batch = claimBatch(nowMillis, leaseUntilMillis);
    int processed = 0;
    for (int i = 0; i < batch.size(); i++) {
      if (closed.get()) {
        releaseRemaining(batch, i, leaseUntilMillis);
        break;
      }
      if (clock.millis() >= leaseUntilMillis) {
        LOGGER.log(
            System.Logger.Level.WARNING,
            "Outbox claim lease expired mid-batch after {0}/{1} events",
            processed,
            batch.size());
        break;
      }
      processEvent(batch.get(i), leaseUntilMillis);
      processed++;
    }
    return processed;
  }

  /**
   * Deletes {@code PUBLISHED} events older than {@code retention} and returns the number of removed
   * rows.
   */
  public int purgePublishedOlderThan(Duration retention) {
    Objects.requireNonNull(retention, "retention must not be null");
    if (retention.isZero() || retention.isNegative() || retention.toMillis() < 1L) {
      throw new IllegalArgumentException("retention must be >= 1ms");
    }
    long cutoffMillis = clock.millis() - retention.toMillis();
    return database.update(
        "DELETE FROM " + tableName + " WHERE status = ? AND created_at_millis <= ?",
        OutboxEvent.Status.PUBLISHED.name(),
        cutoffMillis);
  }

  /** Returns current {@link OutboxStats} counts grouped by lifecycle status. */
  public OutboxStats stats() {
    var rows =
        database
            .writer()
            .query(
                statsSql,
                row -> {
                  String status = Objects.requireNonNull(row.getString("status"));
                  long count = row.getLong("cnt");
                  return new StatusCount(OutboxEvent.Status.valueOf(status), count);
                });
    long pending = 0;
    long published = 0;
    long deadLetter = 0;
    for (StatusCount sc : rows) {
      if (sc.status() == OutboxEvent.Status.PENDING) {
        pending = sc.count();
      } else if (sc.status() == OutboxEvent.Status.PUBLISHED) {
        published = sc.count();
      } else {
        deadLetter = sc.count();
      }
    }
    return new OutboxStats(pending, published, deadLetter);
  }

  @Override
  public void start() {
    if (closed.get()) {
      throw new IllegalStateException("OutboxRelay '" + tableName + "' is already closed");
    }
    if (running.compareAndSet(false, true)) {
      scheduler.start();
    }
  }

  @Override
  public void stop(Duration timeout) {
    Objects.requireNonNull(timeout, "timeout must not be null");
    if (closed.compareAndSet(false, true)) {
      running.set(false);
      scheduler.stop(timeout);
    }
  }

  @Override
  public void close() {
    stop(DEFAULT_CLOSE_TIMEOUT);
  }

  /** Returns whether the background polling scheduler is currently running. */
  public boolean isRunning() {
    return running.get() && !closed.get();
  }

  /** Returns whether this relay has been stopped/closed. */
  public boolean isClosed() {
    return closed.get();
  }

  /** Returns the configured outbox table name. */
  public String tableName() {
    return tableName;
  }

  private void pollSafely() {
    try {
      pollOnce();
    } catch (RuntimeException e) {
      LOGGER.log(System.Logger.Level.WARNING, "Outbox poll cycle failed", e);
    }
  }

  private List<OutboxEvent> claimBatch(long nowMillis, long leaseUntilMillis) {
    return database.inTransaction(
        tx -> {
          List<OutboxEvent> events = queryDueEvents(tx, nowMillis);
          if (!events.isEmpty()) {
            List<Object[]> leaseUpdates =
                events.stream()
                    .map(
                        e ->
                            new Object[] {
                              leaseUntilMillis, e.id(), OutboxEvent.Status.PENDING.name()
                            })
                    .toList();
            tx.batchUpdate(leaseSql, leaseUpdates);
          }
          return events;
        });
  }

  private void probeSkipLockedOnce() {
    if (skipLockedProbed.get()) {
      return;
    }
    probeLock.lock();
    try {
      if (skipLockedProbed.get()) {
        return;
      }
      database
          .writer()
          .query(
              claimSkipLockedSql, OutboxSchema::mapRow, OutboxEvent.Status.PENDING.name(), 0L, 1);
      skipLockedProbed.set(true);
    } catch (DatabaseException ex) {
      String sqlState = ex.sqlState();
      if (sqlState != null && (sqlState.startsWith("42") || sqlState.startsWith("0A"))) {
        skipLockedSupported.set(false);
        skipLockedProbed.set(true);
      }
    } finally {
      probeLock.unlock();
    }
  }

  private void releaseRemaining(List<OutboxEvent> batch, int fromIndex, long leaseUntilMillis) {
    long nowMillis = clock.millis();
    List<Object[]> params =
        batch.subList(fromIndex, batch.size()).stream()
            .map(
                e ->
                    new Object[] {
                      nowMillis, e.id(), OutboxEvent.Status.PENDING.name(), leaseUntilMillis
                    })
            .toList();
    try {
      database.batchUpdate(releaseUnprocessedSql, params);
    } catch (RuntimeException ex) {
      LOGGER.log(
          System.Logger.Level.WARNING, "Failed to release unprocessed outbox events on stop", ex);
    }
  }

  private List<OutboxEvent> queryDueEvents(io.kestrel.jdbc.Transaction tx, long nowMillis) {
    String pending = OutboxEvent.Status.PENDING.name();
    String sql = skipLockedSupported.get() ? claimSkipLockedSql : claimForUpdateSql;
    return tx.query(sql, OutboxSchema::mapRow, pending, nowMillis, batchSize);
  }

  private void processEvent(OutboxEvent event, long leaseUntilMillis) {
    try {
      dispatcher.dispatch(event);
    } catch (Exception failure) {
      recordFailure(event, leaseUntilMillis, failure);
      return;
    }
    try {
      int updated =
          database.update(
              markPublishedSql,
              OutboxEvent.Status.PUBLISHED.name(),
              event.id(),
              OutboxEvent.Status.PENDING.name(),
              leaseUntilMillis);
      if (updated == 0) {
        LOGGER.log(
            System.Logger.Level.WARNING,
            "Outbox event {0} ({1}) lost claim lease before markPublished",
            event.id(),
            event.eventType());
      }
    } catch (RuntimeException ex) {
      LOGGER.log(
          System.Logger.Level.WARNING,
          "Dispatched outbox event " + event.id() + " but markPublished failed",
          ex);
    }
  }

  private void recordFailure(OutboxEvent event, long leaseUntilMillis, Exception failure) {
    int nextAttempts = event.attempts() + 1;
    String errorMessage = OutboxSchema.truncateError(failure);
    if (nextAttempts >= maxAttempts) {
      int updated =
          database.update(
              markDeadLetterSql,
              OutboxEvent.Status.DEAD_LETTER.name(),
              nextAttempts,
              errorMessage,
              event.id(),
              OutboxEvent.Status.PENDING.name(),
              leaseUntilMillis);
      if (updated == 0) {
        LOGGER.log(
            System.Logger.Level.WARNING,
            "Outbox event {0} lost claim lease before DEAD_LETTER update",
            event.id());
      } else {
        LOGGER.log(
            System.Logger.Level.ERROR,
            "Outbox event {0} ({1}) moved to DEAD_LETTER after {2} attempts",
            event.id(),
            event.eventType(),
            nextAttempts);
      }
      return;
    }
    long delayMillis = OutboxSchema.computeBackoffMillis(initialBackoff, maxBackoff, nextAttempts);
    long nextAttemptAtMillis = clock.millis() + delayMillis;
    int updated =
        database.update(
            markRetrySql,
            nextAttempts,
            nextAttemptAtMillis,
            errorMessage,
            event.id(),
            OutboxEvent.Status.PENDING.name(),
            leaseUntilMillis);
    if (updated == 0) {
      LOGGER.log(
          System.Logger.Level.WARNING,
          "Outbox event {0} lost claim lease before retry update",
          event.id());
    }
  }

  private record StatusCount(OutboxEvent.Status status, long count) {}

  /** Fluent builder for {@link OutboxRelay}. */
  public static final class Builder {

    private final Database database;
    private final OutboxDispatcher dispatcher;
    private String tableName = OutboxSchema.DEFAULT_TABLE_NAME;
    private Duration pollInterval = Duration.ofSeconds(1);
    private int batchSize = 50;
    private int maxAttempts = 10;
    private Duration initialBackoff = Duration.ofSeconds(1);
    private Duration maxBackoff = Duration.ofMinutes(5);
    private Duration claimLease = Duration.ofSeconds(60);
    private boolean skipLocked = true;
    private boolean autoCreateTable = true;
    private Clock clock = Clock.systemUTC();

    private Builder(Database database, OutboxDispatcher dispatcher) {
      this.database = Objects.requireNonNull(database, "database must not be null");
      this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher must not be null");
    }

    /** Sets the outbox table name (default {@code "kestrel_outbox"}). */
    public Builder tableName(String tableName) {
      this.tableName = OutboxSchema.validateTableName(tableName);
      return this;
    }

    /** Sets the fixed-delay polling interval (default {@code PT1S}). */
    public Builder pollInterval(Duration pollInterval) {
      this.pollInterval = OutboxSchema.requirePositiveDuration(pollInterval, "pollInterval");
      return this;
    }

    /** Sets the maximum number of events claimed per poll (default {@code 50}). */
    public Builder batchSize(int batchSize) {
      if (batchSize <= 0) {
        throw new IllegalArgumentException("batchSize must be > 0");
      }
      this.batchSize = batchSize;
      return this;
    }

    /** Sets the maximum delivery attempts before moving to {@code DEAD_LETTER} (default 10). */
    public Builder maxAttempts(int maxAttempts) {
      if (maxAttempts <= 0) {
        throw new IllegalArgumentException("maxAttempts must be > 0");
      }
      this.maxAttempts = maxAttempts;
      return this;
    }

    /**
     * Sets the initial exponential backoff delay after the first failure (default {@code PT1S}).
     */
    public Builder initialBackoff(Duration initialBackoff) {
      this.initialBackoff = OutboxSchema.requirePositiveDuration(initialBackoff, "initialBackoff");
      return this;
    }

    /** Sets the maximum exponential backoff delay cap (default {@code PT5M}). */
    public Builder maxBackoff(Duration maxBackoff) {
      this.maxBackoff = OutboxSchema.requirePositiveDuration(maxBackoff, "maxBackoff");
      return this;
    }

    /** Sets the claim lease duration preventing duplicate concurrent delivery (default 60s). */
    public Builder claimLease(Duration claimLease) {
      this.claimLease = OutboxSchema.requirePositiveDuration(claimLease, "claimLease");
      return this;
    }

    /** Enables or disables {@code FOR UPDATE SKIP LOCKED} probing (default {@code true}). */
    public Builder skipLocked(boolean skipLocked) {
      this.skipLocked = skipLocked;
      return this;
    }

    /** Enables or disables automatic {@code CREATE TABLE IF NOT EXISTS} on build. */
    public Builder autoCreateTable(boolean autoCreateTable) {
      this.autoCreateTable = autoCreateTable;
      return this;
    }

    /** Sets the {@link Clock} used for scheduling and retry timestamps. */
    public Builder clock(Clock clock) {
      this.clock = Objects.requireNonNull(clock, "clock must not be null");
      return this;
    }

    /** Builds the {@link OutboxRelay}. */
    public OutboxRelay build() {
      if (maxBackoff.compareTo(initialBackoff) < 0) {
        throw new IllegalArgumentException("maxBackoff must be >= initialBackoff");
      }
      return new OutboxRelay(this);
    }
  }
}
