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

import io.kestrel.Config;
import io.kestrel.LifecycleComponent;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;

/**
 * Virtual-thread-friendly, zero-reflection JDBC data access facade backed by HikariCP (JEP 491).
 */
public final class Database implements QueryOperations, LifecycleComponent, AutoCloseable {

  private final DatabaseConfig config;
  private final HikariDataSource dataSource;
  private final AtomicBoolean closed = new AtomicBoolean();

  private Database(DatabaseConfig config, HikariDataSource dataSource) {
    this.config = config;
    this.dataSource = dataSource;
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
    return new Database(config, ds);
  }

  /**
   * Creates a {@link Database} pool from {@link Config} under the given prefix.
   *
   * @param config Kestrel configuration source.
   * @param prefix Key prefix (e.g., {@code "db"}).
   * @return Ready-to-use {@link Database}.
   */
  public static Database fromConfig(Config config, String prefix) {
    return create(DatabaseConfig.fromConfig(config, prefix));
  }

  @Override
  public <T> List<T> query(String sql, RowMapper<T> mapper, Object... params) {
    SqlGuard.validateQuery(sql, config.forbidSelectStar());
    try (Connection conn = acquireConnection()) {
      return JdbcSupport.query(conn, sql, mapper, params);
    } catch (SQLException e) {
      throw new DatabaseException("Failed to close JDBC connection", e);
    }
  }

  @Override
  public <T> Optional<T> queryOne(String sql, RowMapper<T> mapper, Object... params) {
    SqlGuard.validateQuery(sql, config.forbidSelectStar());
    try (Connection conn = acquireConnection()) {
      return JdbcSupport.queryOne(conn, sql, mapper, params);
    } catch (SQLException e) {
      throw new DatabaseException("Failed to close JDBC connection", e);
    }
  }

  @Override
  public int update(String sql, Object... params) {
    try (Connection conn = acquireConnection()) {
      return JdbcSupport.update(conn, sql, params);
    } catch (SQLException e) {
      throw new DatabaseException("Failed to close JDBC connection", e);
    }
  }

  @Override
  public OptionalLong insertAndReturnKey(String sql, Object... params) {
    try (Connection conn = acquireConnection()) {
      return JdbcSupport.insertAndReturnKey(conn, sql, params);
    } catch (SQLException e) {
      throw new DatabaseException("Failed to close JDBC connection", e);
    }
  }

  @Override
  public int[] batchUpdate(String sql, List<Object[]> batchParams) {
    try (Connection conn = acquireConnection()) {
      return JdbcSupport.batchUpdate(conn, sql, batchParams);
    } catch (SQLException e) {
      throw new DatabaseException("Failed to close JDBC connection", e);
    }
  }

  @Override
  public void execute(String sql) {
    try (Connection conn = acquireConnection()) {
      JdbcSupport.execute(conn, sql);
    } catch (SQLException e) {
      throw new DatabaseException("Failed to close JDBC connection", e);
    }
  }

  /**
   * Executes {@code work} within a single JDBC transaction, committing on normal return or rolling
   * back on exception or {@link Transaction#setRollbackOnly()}.
   *
   * @param work Transactional callback.
   * @param <T> Return type.
   * @return Value produced by {@code work}.
   */
  public <T> T inTransaction(Function<Transaction, T> work) {
    Objects.requireNonNull(work, "work must not be null");
    try (Connection conn = acquireConnection()) {
      boolean previousAutoCommit = conn.getAutoCommit();
      conn.setAutoCommit(false);
      JdbcTransaction tx = new JdbcTransaction(conn, config.forbidSelectStar());
      try {
        T result = work.apply(tx);
        if (tx.isRollbackOnly()) {
          conn.rollback();
        } else {
          conn.commit();
        }
        return result;
      } catch (Throwable thrown) {
        rollbackQuietly(conn, thrown);
        throw rethrow(thrown);
      } finally {
        restoreAutoCommit(conn, previousAutoCommit);
      }
    } catch (SQLException e) {
      throw new DatabaseException("Transaction failed: " + e.getMessage(), e);
    }
  }

  /**
   * Executes a void {@code work} callback within a single JDBC transaction.
   *
   * @param work Transactional callback.
   */
  public void inTransactionVoid(Consumer<Transaction> work) {
    Objects.requireNonNull(work, "work must not be null");
    inTransaction(
        tx -> {
          work.accept(tx);
          return Boolean.TRUE;
        });
  }

  /**
   * Probes pool connectivity within {@link DatabaseConfig#validationTimeout()}.
   *
   * @return {@code true} if the pool is open and a connection validates successfully.
   */
  public boolean isHealthy() {
    if (isClosed()) {
      return false;
    }
    int timeoutSeconds = Math.max(1, (int) config.validationTimeout().toSeconds());
    try (Connection conn = acquireConnection()) {
      return conn.isValid(timeoutSeconds);
    } catch (RuntimeException | SQLException ignored) {
      return false;
    }
  }

  /**
   * Returns a snapshot of current pool utilization metrics.
   *
   * @return Current {@link DatabaseStats}.
   */
  public DatabaseStats stats() {
    if (isClosed()) {
      return new DatabaseStats(0, 0, 0, 0);
    }
    HikariPoolMXBean bean = dataSource.getHikariPoolMXBean();
    if (bean == null) {
      return new DatabaseStats(0, 0, 0, 0);
    }
    return new DatabaseStats(
        bean.getActiveConnections(),
        bean.getIdleConnections(),
        bean.getTotalConnections(),
        bean.getThreadsAwaitingConnection());
  }

  /**
   * Returns the configured logical pool name.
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
    return closed.get() || dataSource.isClosed();
  }

  @Override
  public void start() {
    if (closed.get()) {
      throw new IllegalStateException(
          "Database pool '" + config.poolName() + "' is already closed");
    }
  }

  @Override
  public void stop(Duration timeout) {
    close();
  }

  @Override
  public void close() {
    if (closed.compareAndSet(false, true)) {
      dataSource.close();
    }
  }

  private Connection acquireConnection() {
    if (isClosed()) {
      throw new IllegalStateException("Database pool '" + config.poolName() + "' is closed");
    }
    try {
      return dataSource.getConnection();
    } catch (SQLException e) {
      throw new DatabaseException("Failed to acquire JDBC connection: " + e.getMessage(), e);
    }
  }

  private static void rollbackQuietly(Connection conn, Throwable primary) {
    try {
      conn.rollback();
    } catch (SQLException rollbackError) {
      primary.addSuppressed(rollbackError);
    }
  }

  private static void restoreAutoCommit(Connection conn, boolean previousAutoCommit) {
    try {
      conn.setAutoCommit(previousAutoCommit);
    } catch (SQLException ignored) {
      // Connection is returning to pool or closing after failure.
    }
  }

  private static RuntimeException rethrow(Throwable thrown) {
    if (thrown instanceof RuntimeException re) {
      return re;
    }
    if (thrown instanceof Error err) {
      throw err;
    }
    return new DatabaseException("Transaction failed: " + thrown.getMessage(), thrown);
  }

  private static final class JdbcTransaction implements Transaction {

    private final Connection connection;
    private final boolean forbidSelectStar;
    private boolean rollbackOnly;

    private JdbcTransaction(Connection connection, boolean forbidSelectStar) {
      this.connection = connection;
      this.forbidSelectStar = forbidSelectStar;
    }

    @Override
    public <T> List<T> query(String sql, RowMapper<T> mapper, Object... params) {
      SqlGuard.validateQuery(sql, forbidSelectStar);
      return JdbcSupport.query(connection, sql, mapper, params);
    }

    @Override
    public <T> Optional<T> queryOne(String sql, RowMapper<T> mapper, Object... params) {
      SqlGuard.validateQuery(sql, forbidSelectStar);
      return JdbcSupport.queryOne(connection, sql, mapper, params);
    }

    @Override
    public int update(String sql, Object... params) {
      return JdbcSupport.update(connection, sql, params);
    }

    @Override
    public OptionalLong insertAndReturnKey(String sql, Object... params) {
      return JdbcSupport.insertAndReturnKey(connection, sql, params);
    }

    @Override
    public int[] batchUpdate(String sql, List<Object[]> batchParams) {
      return JdbcSupport.batchUpdate(connection, sql, batchParams);
    }

    @Override
    public void execute(String sql) {
      JdbcSupport.execute(connection, sql);
    }

    @Override
    public void setRollbackOnly() {
      this.rollbackOnly = true;
    }

    @Override
    public boolean isRollbackOnly() {
      return rollbackOnly;
    }
  }
}
