package io.kestrel.jdbc;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Function;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;

/** Active {@link Transaction} bound to a single JDBC connection. */
final class JdbcTransaction implements Transaction {

  private final Connection connection;
  private final boolean forbidSelectStar;
  private final boolean readOnly;
  private boolean rollbackOnly;

  JdbcTransaction(Connection connection, boolean forbidSelectStar, boolean readOnly) {
    this.connection = connection;
    this.forbidSelectStar = forbidSelectStar;
    this.readOnly = readOnly;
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
    ensureWritable();
    return JdbcSupport.update(connection, sql, params);
  }

  @Override
  public OptionalLong insertAndReturnKey(String sql, Object... params) {
    ensureWritable();
    return JdbcSupport.insertAndReturnKey(connection, sql, params);
  }

  @Override
  public int[] batchUpdate(String sql, List<Object[]> batchParams) {
    ensureWritable();
    return JdbcSupport.batchUpdate(connection, sql, batchParams);
  }

  @Override
  public void execute(String sql) {
    ensureWritable();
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

  private void ensureWritable() {
    if (readOnly) {
      throw new DatabaseException(
          "Write operations are not permitted inside a read-only transaction");
    }
  }

  static <T> T runNew(
      Database owner,
      Connection conn,
      boolean forbidSelectStar,
      boolean readOnly,
      boolean onReaderPool,
      Function<Transaction, T> work)
      throws SQLException {
    boolean previousAutoCommit = conn.getAutoCommit();
    boolean previousReadOnly = conn.isReadOnly();
    JdbcTransaction tx = new JdbcTransaction(conn, forbidSelectStar, readOnly);
    try {
      if (readOnly) {
        conn.setReadOnly(true);
      }
      conn.setAutoCommit(false);
      T result =
          TransactionContext.runBound(owner, tx, readOnly, onReaderPool, () -> work.apply(tx));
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
      restoreConnectionFlags(conn, previousAutoCommit, previousReadOnly);
    }
  }

  static <T> T runNested(
      Database owner,
      TransactionContext.ActiveTx active,
      boolean readOnly,
      Function<Transaction, T> work) {
    if (!readOnly && active.readOnly()) {
      throw new DatabaseException(
          "Cannot start a write transaction inside a read-only transaction");
    }
    Transaction nestedTx =
        (readOnly && !active.readOnly())
            ? new ReadOnlyTransaction(active.transaction())
            : active.transaction();
    try {
      return TransactionContext.runBound(
          owner, nestedTx, readOnly, active.onReaderPool(), () -> work.apply(nestedTx));
    } catch (Throwable thrown) {
      active.transaction().setRollbackOnly();
      throw rethrow(thrown);
    }
  }

  static <T> T executeStandaloneWrite(Connection conn, Function<Connection, T> action)
      throws SQLException {
    boolean manualCommit = !conn.getAutoCommit();
    try {
      T result = action.apply(conn);
      if (manualCommit) {
        conn.commit();
      }
      return result;
    } catch (Throwable thrown) {
      if (manualCommit) {
        rollbackQuietly(conn, thrown);
      }
      throw rethrow(thrown);
    }
  }

  static boolean validatePool(HikariDataSource ds, int timeoutSeconds) {
    try (Connection conn = ds.getConnection()) {
      return conn.isValid(timeoutSeconds);
    } catch (RuntimeException | SQLException ignored) {
      return false;
    }
  }

  static DatabaseStats poolStats(boolean closed, HikariDataSource ds) {
    if (closed) {
      return new DatabaseStats(0, 0, 0, 0);
    }
    HikariPoolMXBean bean = ds.getHikariPoolMXBean();
    if (bean == null) {
      return new DatabaseStats(0, 0, 0, 0);
    }
    return new DatabaseStats(
        bean.getActiveConnections(),
        bean.getIdleConnections(),
        bean.getTotalConnections(),
        bean.getThreadsAwaitingConnection());
  }

  private static void rollbackQuietly(Connection conn, Throwable primary) {
    try {
      conn.rollback();
    } catch (SQLException rollbackError) {
      primary.addSuppressed(rollbackError);
    }
  }

  private static void restoreConnectionFlags(
      Connection conn, boolean previousAutoCommit, boolean previousReadOnly) {
    try {
      conn.setAutoCommit(previousAutoCommit);
    } catch (SQLException ignored) {
      // Connection is returning to pool or closing after failure.
    }
    try {
      conn.setReadOnly(previousReadOnly);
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

  private static final class ReadOnlyTransaction implements Transaction {

    private final Transaction delegate;

    private ReadOnlyTransaction(Transaction delegate) {
      this.delegate = delegate;
    }

    @Override
    public <T> List<T> query(String sql, RowMapper<T> mapper, Object... params) {
      return delegate.query(sql, mapper, params);
    }

    @Override
    public <T> Optional<T> queryOne(String sql, RowMapper<T> mapper, Object... params) {
      return delegate.queryOne(sql, mapper, params);
    }

    @Override
    public int update(String sql, Object... params) {
      throw new DatabaseException(
          "Write operations are not permitted inside a read-only transaction");
    }

    @Override
    public OptionalLong insertAndReturnKey(String sql, Object... params) {
      throw new DatabaseException(
          "Write operations are not permitted inside a read-only transaction");
    }

    @Override
    public int[] batchUpdate(String sql, List<Object[]> batchParams) {
      throw new DatabaseException(
          "Write operations are not permitted inside a read-only transaction");
    }

    @Override
    public void execute(String sql) {
      throw new DatabaseException(
          "Write operations are not permitted inside a read-only transaction");
    }

    @Override
    public void setRollbackOnly() {
      delegate.setRollbackOnly();
    }

    @Override
    public boolean isRollbackOnly() {
      return delegate.isRollbackOnly();
    }
  }
}
