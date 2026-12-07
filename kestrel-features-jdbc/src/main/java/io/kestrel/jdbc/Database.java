package io.kestrel.jdbc;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import io.kestrel.Config;
import io.kestrel.LifecycleComponent;

import com.zaxxer.hikari.HikariDataSource;
import org.jspecify.annotations.Nullable;

/**
 * Virtual-thread-friendly, zero-reflection JDBC data access facade backed by HikariCP (JEP 491),
 * supporting optional primary/reader connection pools and Java 25 {@link ScopedValue} ambient
 * transactions.
 */
public final class Database implements QueryOperations, LifecycleComponent, AutoCloseable {

  private final DatabaseConfig config;
  private final @Nullable DatabaseConfig readerConfig;
  private final HikariDataSource dataSource;
  private final @Nullable HikariDataSource readerDataSource;
  private final AtomicBoolean closed = new AtomicBoolean();

  private Database(
      DatabaseConfig config,
      @Nullable DatabaseConfig readerConfig,
      HikariDataSource dataSource,
      @Nullable HikariDataSource readerDataSource) {
    this.config = config;
    this.readerConfig = readerConfig;
    this.dataSource = dataSource;
    this.readerDataSource = readerDataSource;
  }

  /**
   * Creates and starts a {@link Database} pool using the provided configuration.
   *
   * @param config Database pool configuration.
   * @return Ready-to-use {@link Database}.
   */
  public static Database create(DatabaseConfig config) {
    Objects.requireNonNull(config, "config must not be null");
    HikariDataSource ds = new HikariDataSource(config.toHikariConfig());
    return new Database(config, null, ds, null);
  }

  /**
   * Creates and starts a {@link Database} with separate primary writer and read-only replica pools.
   *
   * @param writerConfig Primary writer pool configuration.
   * @param readerConfig Read-only replica pool configuration.
   * @return Ready-to-use {@link Database}.
   */
  public static Database create(DatabaseConfig writerConfig, DatabaseConfig readerConfig) {
    Objects.requireNonNull(writerConfig, "writerConfig must not be null");
    Objects.requireNonNull(readerConfig, "readerConfig must not be null");
    HikariDataSource writerDs = new HikariDataSource(writerConfig.toHikariConfig());
    try {
      HikariDataSource readerDs = new HikariDataSource(readerConfig.toHikariConfig(true));
      return new Database(writerConfig, readerConfig, writerDs, readerDs);
    } catch (RuntimeException | Error ex) {
      writerDs.close();
      throw ex;
    }
  }

  /**
   * Creates a {@link Database} pool (and optional {@code <prefix>.reader} pool) from {@link
   * Config}.
   *
   * @param config Kestrel configuration source.
   * @param prefix Key prefix (e.g., {@code "db"}).
   * @return Ready-to-use {@link Database}.
   */
  public static Database fromConfig(Config config, String prefix) {
    DatabaseConfig writerConfig = DatabaseConfig.fromConfig(config, prefix);
    DatabaseConfig readerConfig = DatabaseConfig.fromReaderConfig(config, prefix, writerConfig);
    return readerConfig != null ? create(writerConfig, readerConfig) : create(writerConfig);
  }

  @Override
  public <T> List<T> query(String sql, RowMapper<T> mapper, Object... params) {
    TransactionContext.ActiveTx active = TransactionContext.currentFor(this);
    if (active != null) {
      return active.transaction().query(sql, mapper, params);
    }
    SqlGuard.validateQuery(sql, readGuardFlag());
    try (Connection conn = acquireReaderConnection()) {
      return JdbcSupport.query(conn, sql, mapper, params);
    } catch (SQLException e) {
      throw new DatabaseException("Failed to close JDBC connection", e);
    }
  }

  @Override
  public <T> Optional<T> queryOne(String sql, RowMapper<T> mapper, Object... params) {
    TransactionContext.ActiveTx active = TransactionContext.currentFor(this);
    if (active != null) {
      return active.transaction().queryOne(sql, mapper, params);
    }
    SqlGuard.validateQuery(sql, readGuardFlag());
    try (Connection conn = acquireReaderConnection()) {
      return JdbcSupport.queryOne(conn, sql, mapper, params);
    } catch (SQLException e) {
      throw new DatabaseException("Failed to close JDBC connection", e);
    }
  }

  @Override
  public int update(String sql, Object... params) {
    TransactionContext.ActiveTx active = TransactionContext.currentFor(this);
    if (active != null) {
      return active.transaction().update(sql, params);
    }
    try (Connection conn = acquireWriterConnection()) {
      return JdbcTransaction.executeStandaloneWrite(conn, c -> JdbcSupport.update(c, sql, params));
    } catch (SQLException e) {
      throw new DatabaseException("Failed to close JDBC connection", e);
    }
  }

  @Override
  public OptionalLong insertAndReturnKey(String sql, Object... params) {
    TransactionContext.ActiveTx active = TransactionContext.currentFor(this);
    if (active != null) {
      return active.transaction().insertAndReturnKey(sql, params);
    }
    try (Connection conn = acquireWriterConnection()) {
      return JdbcTransaction.executeStandaloneWrite(
          conn, c -> JdbcSupport.insertAndReturnKey(c, sql, params));
    } catch (SQLException e) {
      throw new DatabaseException("Failed to close JDBC connection", e);
    }
  }

  @Override
  public int[] batchUpdate(String sql, List<Object[]> batchParams) {
    TransactionContext.ActiveTx active = TransactionContext.currentFor(this);
    if (active != null) {
      return active.transaction().batchUpdate(sql, batchParams);
    }
    try (Connection conn = acquireWriterConnection()) {
      return JdbcTransaction.executeStandaloneWrite(
          conn, c -> JdbcSupport.batchUpdate(c, sql, batchParams));
    } catch (SQLException e) {
      throw new DatabaseException("Failed to close JDBC connection", e);
    }
  }

  @Override
  public void execute(String sql) {
    TransactionContext.ActiveTx active = TransactionContext.currentFor(this);
    if (active != null) {
      active.transaction().execute(sql);
      return;
    }
    try (Connection conn = acquireWriterConnection()) {
      JdbcTransaction.executeStandaloneWrite(
          conn,
          c -> {
            JdbcSupport.execute(c, sql);
            return Boolean.TRUE;
          });
    } catch (SQLException e) {
      throw new DatabaseException("Failed to close JDBC connection", e);
    }
  }

  /**
   * Returns a {@link QueryOperations} view pinned strictly to the primary writer pool, allowing
   * standalone reads to bypass replica lag when needed.
   *
   * @return Writer-pinned {@link QueryOperations}.
   */
  public QueryOperations writer() {
    return new WriterQueryOperations(this);
  }

  /**
   * Executes {@code work} in a brand-new independent writer transaction, ignoring any outer ambient
   * transaction bound to the current scope.
   */
  public <T> T inNewTransaction(Function<Transaction, T> work) {
    Objects.requireNonNull(work, "work must not be null");
    try (Connection conn = acquireWriterConnection()) {
      return JdbcTransaction.runNew(this, conn, config.forbidSelectStar(), false, false, work);
    } catch (SQLException e) {
      throw new DatabaseException("Transaction failed: " + e.getMessage(), e);
    }
  }

  /**
   * Executes {@code work} within a single JDBC transaction, binding it to the current Java 25
   * {@link ScopedValue} transaction scope.
   *
   * @param work Transactional callback.
   * @param <T> Return type.
   * @return Value produced by {@code work}.
   */
  public <T> T inTransaction(Function<Transaction, T> work) {
    Objects.requireNonNull(work, "work must not be null");
    return executeTransaction(false, work);
  }

  /**
   * Executes {@code work} within a short ambient JDBC transaction bound via Java 25 {@link
   * ScopedValue} so all {@code Database} and {@code @Repository} calls inside share the connection.
   *
   * @param work Transactional supplier.
   * @param <T> Return type.
   * @return Value produced by {@code work}.
   */
  public <T> T inTransaction(Supplier<T> work) {
    Objects.requireNonNull(work, "work must not be null");
    return executeTransaction(false, tx -> work.get());
  }

  /**
   * Executes a void {@code work} callback within a single JDBC transaction.
   *
   * @param work Transactional callback.
   */
  public void inTransactionVoid(Consumer<Transaction> work) {
    Objects.requireNonNull(work, "work must not be null");
    executeTransaction(
        false,
        tx -> {
          work.accept(tx);
          return Boolean.TRUE;
        });
  }

  /**
   * Executes a void {@code work} runnable within a short ambient JDBC transaction.
   *
   * @param work Transactional runnable.
   */
  public void inTransactionVoid(Runnable work) {
    Objects.requireNonNull(work, "work must not be null");
    executeTransaction(
        false,
        tx -> {
          work.run();
          return Boolean.TRUE;
        });
  }

  /**
   * Executes {@code work} within a read-only transaction (using the reader pool when configured).
   *
   * @param work Read-only transactional callback.
   * @param <T> Return type.
   * @return Value produced by {@code work}.
   */
  public <T> T inTransactionReadOnly(Function<Transaction, T> work) {
    Objects.requireNonNull(work, "work must not be null");
    return executeTransaction(true, work);
  }

  /**
   * Executes {@code work} within an ambient read-only transaction (using the reader pool when
   * configured).
   *
   * @param work Read-only transactional supplier.
   * @param <T> Return type.
   * @return Value produced by {@code work}.
   */
  public <T> T inTransactionReadOnly(Supplier<T> work) {
    Objects.requireNonNull(work, "work must not be null");
    return executeTransaction(true, tx -> work.get());
  }

  /**
   * Executes a void {@code work} callback within a read-only transaction.
   *
   * @param work Read-only transactional callback.
   */
  public void inTransactionReadOnlyVoid(Consumer<Transaction> work) {
    Objects.requireNonNull(work, "work must not be null");
    executeTransaction(
        true,
        tx -> {
          work.accept(tx);
          return Boolean.TRUE;
        });
  }

  /**
   * Executes a void {@code work} runnable within an ambient read-only transaction.
   *
   * @param work Read-only transactional runnable.
   */
  public void inTransactionReadOnlyVoid(Runnable work) {
    Objects.requireNonNull(work, "work must not be null");
    executeTransaction(
        true,
        tx -> {
          work.run();
          return Boolean.TRUE;
        });
  }

  /**
   * Probes pool connectivity within validation timeout (checking both writer and reader pools).
   *
   * @return {@code true} if all configured pools are open and validate successfully.
   */
  public boolean isHealthy() {
    if (isClosed()) {
      return false;
    }
    int timeoutSeconds = Math.max(1, (int) config.validationTimeout().toSeconds());
    if (!JdbcTransaction.validatePool(dataSource, timeoutSeconds)) {
      return false;
    }
    if (readerDataSource != null && readerConfig != null) {
      int readerTimeout = Math.max(1, (int) readerConfig.validationTimeout().toSeconds());
      return JdbcTransaction.validatePool(readerDataSource, readerTimeout);
    }
    return true;
  }

  /**
   * Returns a snapshot of current primary writer pool utilization metrics.
   *
   * @return Current {@link DatabaseStats}.
   */
  public DatabaseStats stats() {
    return JdbcTransaction.poolStats(isClosed(), dataSource);
  }

  /**
   * Returns whether a dedicated read-only replica pool is configured.
   *
   * @return {@code true} when a reader pool is configured.
   */
  public boolean hasReaderPool() {
    return readerDataSource != null;
  }

  /**
   * Returns utilization metrics for the dedicated reader pool when configured.
   *
   * @return Optional reader {@link DatabaseStats}.
   */
  public Optional<DatabaseStats> readerStats() {
    if (readerDataSource == null) {
      return Optional.empty();
    }
    return Optional.of(JdbcTransaction.poolStats(isClosed(), readerDataSource));
  }

  /**
   * Returns the configured logical primary pool name.
   *
   * @return Pool name.
   */
  public String poolName() {
    return config.poolName();
  }

  /**
   * Returns whether this database pool has been closed.
   *
   * @return {@code true} if closed.
   */
  public boolean isClosed() {
    return closed.get()
        || dataSource.isClosed()
        || (readerDataSource != null && readerDataSource.isClosed());
  }

  @Override
  public void start() {
    if (closed.get()) {
      throw new IllegalStateException(
          "Database pool '" + config.poolName() + "' is already closed");
    }
    DatabaseMigrations migrations = config.migrations();
    if (migrations != null) {
      migrations.migrate(this);
    }
  }

  @Override
  public void stop(Duration timeout) {
    close();
  }

  @Override
  public void close() {
    if (closed.compareAndSet(false, true)) {
      try {
        dataSource.close();
      } finally {
        if (readerDataSource != null) {
          readerDataSource.close();
        }
      }
    }
  }

  <T> List<T> queryOnWriter(String sql, RowMapper<T> mapper, Object... params) {
    TransactionContext.ActiveTx active = TransactionContext.currentFor(this);
    if (active != null && !active.onReaderPool()) {
      return active.transaction().query(sql, mapper, params);
    }
    SqlGuard.validateQuery(sql, config.forbidSelectStar());
    try (Connection conn = acquireWriterConnection()) {
      return JdbcSupport.query(conn, sql, mapper, params);
    } catch (SQLException e) {
      throw new DatabaseException("Failed to close JDBC connection", e);
    }
  }

  <T> Optional<T> queryOneOnWriter(String sql, RowMapper<T> mapper, Object... params) {
    TransactionContext.ActiveTx active = TransactionContext.currentFor(this);
    if (active != null && !active.onReaderPool()) {
      return active.transaction().queryOne(sql, mapper, params);
    }
    SqlGuard.validateQuery(sql, config.forbidSelectStar());
    try (Connection conn = acquireWriterConnection()) {
      return JdbcSupport.queryOne(conn, sql, mapper, params);
    } catch (SQLException e) {
      throw new DatabaseException("Failed to close JDBC connection", e);
    }
  }

  private <T> T executeTransaction(boolean readOnly, Function<Transaction, T> work) {
    TransactionContext.ActiveTx active = TransactionContext.currentFor(this);
    if (active != null) {
      return JdbcTransaction.runNested(this, active, readOnly, work);
    }
    HikariDataSource targetDs =
        (readOnly && readerDataSource != null) ? readerDataSource : dataSource;
    boolean onReaderPool = readOnly && readerDataSource != null;
    boolean forbidSelectStar =
        (readOnly && readerConfig != null)
            ? readerConfig.forbidSelectStar()
            : config.forbidSelectStar();
    try (Connection conn = acquireFrom(targetDs)) {
      return JdbcTransaction.runNew(this, conn, forbidSelectStar, readOnly, onReaderPool, work);
    } catch (SQLException e) {
      throw new DatabaseException("Transaction failed: " + e.getMessage(), e);
    }
  }

  int maximumPoolSize() {
    return config.maximumPoolSize();
  }

  private boolean readGuardFlag() {
    return readerConfig != null ? readerConfig.forbidSelectStar() : config.forbidSelectStar();
  }

  Connection acquireWriterConnection() {
    return acquireFrom(dataSource);
  }

  private Connection acquireReaderConnection() {
    return acquireFrom(readerDataSource != null ? readerDataSource : dataSource);
  }

  private Connection acquireFrom(HikariDataSource ds) {
    if (isClosed()) {
      throw new IllegalStateException("Database pool '" + config.poolName() + "' is closed");
    }
    try {
      return ds.getConnection();
    } catch (SQLException e) {
      throw new DatabaseException("Failed to acquire JDBC connection: " + e.getMessage(), e);
    }
  }
}
