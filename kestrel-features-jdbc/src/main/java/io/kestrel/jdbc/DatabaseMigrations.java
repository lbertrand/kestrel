package io.kestrel.jdbc;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Immutable, zero-reflection SQL schema migration plan and executor.
 *
 * <p>Migrations are registered explicitly via {@link #builder()} (or {@link #of(Migration...)}) and
 * executed transactionally against {@link Database}'s primary writer pool.
 */
public final class DatabaseMigrations {

  /** Default schema history table name. */
  public static final String DEFAULT_TABLE_NAME = "kestrel_schema_history";

  private static final System.Logger LOG = System.getLogger(DatabaseMigrations.class.getName());
  private static final ReentrantLock SINGLE_POOL_LOCK = new ReentrantLock();

  private final List<Migration> migrations;
  private final String tableName;
  private final boolean baselineOnEmpty;

  private DatabaseMigrations(Builder builder) {
    this.migrations = List.copyOf(builder.migrationsByVersion.values());
    this.tableName = builder.tableName;
    this.baselineOnEmpty = builder.baselineOnEmpty;
  }

  /**
   * Starts building a {@link DatabaseMigrations} instance.
   *
   * @return A new {@link Builder}.
   */
  public static Builder builder() {
    return new Builder();
  }

  /**
   * Creates a {@link DatabaseMigrations} instance from an array of {@link Migration}s using the
   * default history table name.
   *
   * @param migrations Migrations to register.
   * @return Immutable {@link DatabaseMigrations}.
   */
  public static DatabaseMigrations of(Migration... migrations) {
    Objects.requireNonNull(migrations, "migrations must not be null");
    Builder builder = builder();
    for (Migration migration : migrations) {
      builder.add(migration);
    }
    return builder.build();
  }

  /**
   * Returns all registered migrations sorted in ascending version order.
   *
   * @return Immutable list of migrations.
   */
  public List<Migration> migrations() {
    return migrations;
  }

  /**
   * Returns the schema history table name.
   *
   * @return History table name.
   */
  public String tableName() {
    return tableName;
  }

  /**
   * Returns whether an empty history table should be baselined without executing SQL scripts.
   *
   * @return {@code true} if baseline-on-empty is enabled.
   */
  public boolean baselineOnEmpty() {
    return baselineOnEmpty;
  }

  /**
   * Ensures the history table exists, verifies checksums and ordering of previously applied
   * migrations, and executes any pending migrations transactionally against the primary writer
   * pool.
   *
   * @param database Target {@link Database}.
   * @return Summary of applied and existing migrations.
   */
  public MigrationResult migrate(Database database) {
    Objects.requireNonNull(database, "database must not be null");
    if (database.maximumPoolSize() <= 1) {
      LOG.log(
          System.Logger.Level.DEBUG,
          "Skipping cross-process DB lock connection for single-connection pool ''{0}''",
          database.poolName());
      SINGLE_POOL_LOCK.lock();
      try {
        return runMigrationsLocked(database);
      } finally {
        SINGLE_POOL_LOCK.unlock();
      }
    }
    String lockTable = tableName + "_lock";
    ensureLockTable(database, lockTable);
    try (java.sql.Connection lockConn = acquireLockConnection(database, lockTable)) {
      try {
        return runMigrationsLocked(database);
      } finally {
        try {
          lockConn.commit();
        } catch (java.sql.SQLException ignored) {
          // Connection closing on return to pool.
        }
      }
    } catch (java.sql.SQLException e) {
      throw new MigrationException("Failed to release migration lock on " + lockTable, e);
    }
  }

  private MigrationResult runMigrationsLocked(Database database) {
    ensureHistoryTable(database);
    Map<Integer, AppliedRow> appliedRows = loadAppliedRows(database);
    if (baselineOnEmpty && appliedRows.isEmpty() && !migrations.isEmpty()) {
      return baselineHistory(database);
    }
    int maxAppliedVersion =
        appliedRows.keySet().stream().mapToInt(Integer::intValue).max().orElse(0);
    List<Migration> pending = new ArrayList<>();
    int alreadyAppliedCount =
        validateAppliedAndCollectPending(appliedRows, maxAppliedVersion, pending);
    List<MigrationResult.AppliedMigration> newlyApplied = applyPending(database, pending);
    int currentVersion =
        newlyApplied.isEmpty() ? maxAppliedVersion : newlyApplied.getLast().version();
    if (!newlyApplied.isEmpty()) {
      LOG.log(
          System.Logger.Level.INFO,
          "Applied {0} schema migration(s) to {1}; current version V{2}",
          newlyApplied.size(),
          database.poolName(),
          currentVersion);
    } else {
      LOG.log(
          System.Logger.Level.DEBUG,
          "Schema for {0} is up to date at version V{1}",
          database.poolName(),
          currentVersion);
    }
    return new MigrationResult(
        newlyApplied.size(), alreadyAppliedCount, currentVersion, newlyApplied);
  }

  private static void ensureLockTable(Database database, String lockTable) {
    try {
      database.execute("CREATE TABLE IF NOT EXISTS " + lockTable + " (id INTEGER PRIMARY KEY)");
    } catch (DatabaseException ex) {
      if (!"23505".equals(ex.sqlState())) {
        throw ex;
      }
    }
    try {
      database.update("INSERT INTO " + lockTable + " (id) VALUES (1)");
    } catch (DatabaseException ex) {
      String sqlState = ex.sqlState();
      if (sqlState == null || !sqlState.startsWith("23")) {
        throw ex;
      }
    }
  }

  private static java.sql.Connection acquireLockConnection(Database database, String lockTable) {
    java.sql.Connection conn = database.acquireWriterConnection();
    try {
      conn.setAutoCommit(false);
      String selectLockSql = "SELECT id FROM " + lockTable + " WHERE id = 1 FOR UPDATE";
      if (JdbcSupport.queryOne(conn, selectLockSql, row -> row.getInt("id")).isEmpty()) {
        seedLockRowBestEffort(database, lockTable);
        if (JdbcSupport.queryOne(conn, selectLockSql, row -> row.getInt("id")).isEmpty()) {
          throw new MigrationException("Migration lock row (id = 1) missing in " + lockTable);
        }
      }
      return conn;
    } catch (RuntimeException | java.sql.SQLException ex) {
      try {
        conn.close();
      } catch (java.sql.SQLException closeErr) {
        ex.addSuppressed(closeErr);
      }
      if (ex instanceof RuntimeException runtime) {
        throw runtime;
      }
      throw new MigrationException("Failed to acquire migration lock on " + lockTable, ex);
    }
  }

  private static void seedLockRowBestEffort(Database database, String lockTable) {
    try {
      database.update("INSERT INTO " + lockTable + " (id) VALUES (1)");
    } catch (DatabaseException ex) {
      String sqlState = ex.sqlState();
      if (sqlState == null || !sqlState.startsWith("23")) {
        throw ex;
      }
    }
  }

  private void ensureHistoryTable(Database database) {
    String ddl =
        "CREATE TABLE IF NOT EXISTS "
            + tableName
            + " ("
            + "version INTEGER PRIMARY KEY, "
            + "description VARCHAR(255) NOT NULL, "
            + "checksum VARCHAR(64) NOT NULL, "
            + "applied_at TIMESTAMP NOT NULL, "
            + "execution_ms BIGINT NOT NULL"
            + ")";
    try {
      database.execute(ddl);
    } catch (MigrationException ex) {
      throw ex;
    } catch (DatabaseException ex) {
      if (!"23505".equals(ex.sqlState())) {
        throw new MigrationException(
            "Failed to create migration history table '" + tableName + "': " + ex.getMessage(), ex);
      }
    }
  }

  private Map<Integer, AppliedRow> loadAppliedRows(Database database) {
    String sql =
        "SELECT version, description, checksum FROM " + tableName + " ORDER BY version ASC";
    try {
      List<AppliedRow> rows =
          database
              .writer()
              .query(
                  sql,
                  row ->
                      new AppliedRow(
                          row.getInt("version"),
                          Objects.requireNonNull(row.getString("description")),
                          Objects.requireNonNull(row.getString("checksum"))));
      Map<Integer, AppliedRow> byVersion = new LinkedHashMap<>();
      for (AppliedRow row : rows) {
        byVersion.put(row.version(), row);
      }
      return byVersion;
    } catch (MigrationException ex) {
      throw ex;
    } catch (DatabaseException ex) {
      throw new MigrationException(
          "Failed to query migration history table '" + tableName + "': " + ex.getMessage(), ex);
    }
  }

  private MigrationResult baselineHistory(Database database) {
    String insertSql =
        "INSERT INTO "
            + tableName
            + " (version, description, checksum, applied_at, execution_ms) VALUES (?, ?, ?, ?, ?)";
    try {
      database.inTransactionVoid(
          tx -> {
            Instant now = Instant.now();
            for (Migration migration : migrations) {
              tx.update(
                  insertSql,
                  migration.version(),
                  migration.description(),
                  migration.checksum(),
                  now,
                  0L);
            }
          });
      int currentVersion = migrations.getLast().version();
      LOG.log(
          System.Logger.Level.INFO,
          "Baselined {0} migration(s) in {1}; current version V{2}",
          migrations.size(),
          database.poolName(),
          currentVersion);
      return new MigrationResult(0, migrations.size(), currentVersion, List.of());
    } catch (MigrationException ex) {
      throw ex;
    } catch (DatabaseException ex) {
      throw new MigrationException("Failed to baseline migrations: " + ex.getMessage(), ex);
    }
  }

  private int validateAppliedAndCollectPending(
      Map<Integer, AppliedRow> appliedRows, int maxAppliedVersion, List<Migration> pending) {
    int alreadyAppliedCount = 0;
    for (Migration migration : migrations) {
      AppliedRow existing = appliedRows.get(migration.version());
      if (existing != null) {
        if (!existing.checksum().equals(migration.checksum())) {
          throw new MigrationException(
              "Checksum mismatch for migration V"
                  + migration.version()
                  + " ("
                  + migration.description()
                  + "): expected "
                  + existing.checksum()
                  + " but found "
                  + migration.checksum());
        }
        alreadyAppliedCount++;
      } else {
        if (migration.version() < maxAppliedVersion) {
          throw new MigrationException(
              "Out-of-order migration V"
                  + migration.version()
                  + " ("
                  + migration.description()
                  + ") cannot be applied after V"
                  + maxAppliedVersion);
        }
        pending.add(migration);
      }
    }
    return alreadyAppliedCount;
  }

  private List<MigrationResult.AppliedMigration> applyPending(
      Database database, List<Migration> pending) {
    List<MigrationResult.AppliedMigration> applied = new ArrayList<>(pending.size());
    String insertSql =
        "INSERT INTO "
            + tableName
            + " (version, description, checksum, applied_at, execution_ms) VALUES (?, ?, ?, ?, ?)";
    for (Migration migration : pending) {
      List<String> statements = SqlScriptSplitter.split(migration.sql());
      long startNanos = System.nanoTime();
      try {
        MigrationResult.AppliedMigration result =
            database.inTransaction(
                tx -> {
                  for (String statement : statements) {
                    tx.execute(statement);
                  }
                  Duration elapsed = Duration.ofNanos(System.nanoTime() - startNanos);
                  tx.update(
                      insertSql,
                      migration.version(),
                      migration.description(),
                      migration.checksum(),
                      Instant.now(),
                      elapsed.toMillis());
                  return new MigrationResult.AppliedMigration(
                      migration.version(), migration.description(), migration.checksum(), elapsed);
                });
        applied.add(result);
      } catch (MigrationException ex) {
        throw ex;
      } catch (DatabaseException ex) {
        throw new MigrationException(
            "Failed to apply migration V"
                + migration.version()
                + " ("
                + migration.description()
                + "): "
                + ex.getMessage(),
            ex);
      }
    }
    return applied;
  }

  static String validateTableName(String tableName) {
    if (tableName == null || tableName.isBlank()) {
      throw new MigrationException("Migration history tableName must not be blank");
    }
    String trimmed = tableName.trim();
    if (!SqlIdentifiers.isValidTableName(trimmed)) {
      throw new MigrationException("Invalid migration history tableName: " + tableName);
    }
    return trimmed;
  }

  private record AppliedRow(int version, String description, String checksum) {}

  /** Fluent builder for {@link DatabaseMigrations}. */
  public static final class Builder {

    private final Map<Integer, Migration> migrationsByVersion = new TreeMap<>();
    private String tableName = DEFAULT_TABLE_NAME;
    private boolean baselineOnEmpty;

    private Builder() {}

    /**
     * Registers a validated {@link Migration}.
     *
     * @param migration Migration to add.
     * @return This builder.
     */
    public Builder add(Migration migration) {
      Objects.requireNonNull(migration, "migration must not be null");
      if (migrationsByVersion.putIfAbsent(migration.version(), migration) != null) {
        throw new MigrationException("Duplicate migration version: V" + migration.version());
      }
      return this;
    }

    /**
     * Registers a SQL migration with automatic SHA-256 checksum calculation.
     *
     * @param version Strictly positive migration version ({@code >= 1}).
     * @param description Human-readable migration description.
     * @param sql SQL script text.
     * @return This builder.
     */
    public Builder add(int version, String description, String sql) {
      return add(Migration.of(version, description, sql));
    }

    /**
     * Loads and registers a SQL migration from an explicit classpath resource path.
     *
     * @param version Strictly positive migration version ({@code >= 1}).
     * @param description Human-readable migration description.
     * @param resourcePath Explicit classpath resource path.
     * @return This builder.
     */
    public Builder addClasspath(int version, String description, String resourcePath) {
      return add(Migration.fromClasspath(version, description, resourcePath));
    }

    /**
     * Sets the schema history table name (default {@value DatabaseMigrations#DEFAULT_TABLE_NAME}).
     *
     * @param tableName SQL identifier (optionally {@code schema.table}).
     * @return This builder.
     */
    public Builder tableName(String tableName) {
      this.tableName = validateTableName(tableName);
      return this;
    }

    /**
     * Configures whether an empty history table should be baselined without executing SQL scripts.
     *
     * @param baselineOnEmpty {@code true} to baseline when the history table is empty.
     * @return This builder.
     */
    public Builder baselineOnEmpty(boolean baselineOnEmpty) {
      this.baselineOnEmpty = baselineOnEmpty;
      return this;
    }

    /**
     * Builds the immutable {@link DatabaseMigrations}.
     *
     * @return Built {@link DatabaseMigrations}.
     */
    public DatabaseMigrations build() {
      return new DatabaseMigrations(this);
    }
  }
}
