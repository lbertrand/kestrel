package io.kestrel.jdbc;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import io.kestrel.Config;
import io.kestrel.exception.ConfigException;

import com.zaxxer.hikari.HikariConfig;
import org.jspecify.annotations.Nullable;

/** Immutable, library-agnostic configuration for {@link Database} connection pools. */
public final class DatabaseConfig {

  private final String jdbcUrl;
  private final @Nullable String username;
  private final @Nullable String password;
  private final @Nullable String driverClassName;
  private final String poolName;
  private final int maximumPoolSize;
  private final int minimumIdle;
  private final Duration connectionTimeout;
  private final Duration idleTimeout;
  private final Duration maxLifetime;
  private final Duration leakDetectionThreshold;
  private final Duration validationTimeout;
  private final @Nullable String connectionTestQuery;
  private final boolean autoCommit;
  private final boolean readOnly;
  private final boolean forbidSelectStar;
  private final Map<String, String> dataSourceProperties;

  private DatabaseConfig(Builder builder) {
    this.jdbcUrl = builder.jdbcUrl;
    this.username = builder.username;
    this.password = builder.password;
    this.driverClassName = builder.driverClassName;
    this.poolName = builder.poolName;
    this.maximumPoolSize = builder.maximumPoolSize;
    this.minimumIdle = builder.minimumIdle;
    this.connectionTimeout = builder.connectionTimeout;
    this.idleTimeout = builder.idleTimeout;
    this.maxLifetime = builder.maxLifetime;
    this.leakDetectionThreshold = builder.leakDetectionThreshold;
    this.validationTimeout = builder.validationTimeout;
    this.connectionTestQuery = builder.connectionTestQuery;
    this.autoCommit = builder.autoCommit;
    this.readOnly = builder.readOnly;
    this.forbidSelectStar = builder.forbidSelectStar;
    this.dataSourceProperties = Map.copyOf(builder.dataSourceProperties);
  }

  /**
   * Starts building a {@link DatabaseConfig} for the given JDBC URL.
   *
   * @param jdbcUrl JDBC connection URL.
   * @return A new {@link Builder}.
   */
  public static Builder builder(String jdbcUrl) {
    return new Builder(jdbcUrl);
  }

  /**
   * Reads a {@link DatabaseConfig} from {@link Config} under the given key prefix without runtime
   * reflection.
   *
   * @param config Kestrel configuration source.
   * @param prefix Key prefix (e.g., {@code "db"}).
   * @return Configured {@link DatabaseConfig}.
   */
  public static DatabaseConfig fromConfig(Config config, String prefix) {
    Objects.requireNonNull(config, "config must not be null");
    Objects.requireNonNull(prefix, "prefix must not be null");
    Config scoped = config.prefixed(prefix);
    String url =
        scoped
            .getString("url")
            .filter(s -> !s.isBlank())
            .orElseThrow(
                () ->
                    new ConfigException(
                        "Missing required database configuration key: "
                            + (prefix.isBlank() ? "url" : prefix + ".url")));
    Builder builder = builder(url);
    scoped.getString("username").ifPresent(builder::username);
    scoped.getString("password").ifPresent(builder::password);
    scoped.getString("driver-class-name").ifPresent(builder::driverClassName);
    scoped.getString("pool-name").ifPresent(builder::poolName);
    scoped.getInt("max-pool-size").ifPresent(builder::maximumPoolSize);
    scoped.getInt("min-idle").ifPresent(builder::minimumIdle);
    scoped.getDuration("connection-timeout").ifPresent(builder::connectionTimeout);
    scoped.getDuration("idle-timeout").ifPresent(builder::idleTimeout);
    scoped.getDuration("max-lifetime").ifPresent(builder::maxLifetime);
    scoped.getDuration("leak-detection-threshold").ifPresent(builder::leakDetectionThreshold);
    scoped.getDuration("validation-timeout").ifPresent(builder::validationTimeout);
    scoped.getString("connection-test-query").ifPresent(builder::connectionTestQuery);
    scoped.getBoolean("auto-commit").ifPresent(builder::autoCommit);
    scoped.getBoolean("read-only").ifPresent(builder::readOnly);
    scoped.getBoolean("forbid-select-star").ifPresent(builder::forbidSelectStar);
    return builder.build();
  }

  static @Nullable DatabaseConfig fromReaderConfig(
      Config config, String prefix, DatabaseConfig writerConfig) {
    Config scoped = config.prefixed(prefix).prefixed("reader");
    String readerUrl = scoped.getString("url").filter(s -> !s.isBlank()).orElse(null);
    if (readerUrl == null) {
      return null;
    }
    Builder builder = builder(readerUrl);
    String effectiveUser = scoped.getString("username").orElse(writerConfig.username);
    if (effectiveUser != null) {
      builder.username(effectiveUser);
    }
    String effectivePass = scoped.getString("password").orElse(writerConfig.password);
    if (effectivePass != null) {
      builder.password(effectivePass);
    }
    String effectiveDriver =
        scoped.getString("driver-class-name").orElse(writerConfig.driverClassName);
    if (effectiveDriver != null) {
      builder.driverClassName(effectiveDriver);
    }
    builder.poolName(scoped.getString("pool-name").orElse(writerConfig.poolName + "-reader"));
    scoped.getInt("max-pool-size").ifPresent(builder::maximumPoolSize);
    scoped.getInt("min-idle").ifPresent(builder::minimumIdle);
    scoped.getDuration("connection-timeout").ifPresent(builder::connectionTimeout);
    scoped.getDuration("idle-timeout").ifPresent(builder::idleTimeout);
    scoped.getDuration("max-lifetime").ifPresent(builder::maxLifetime);
    scoped.getDuration("leak-detection-threshold").ifPresent(builder::leakDetectionThreshold);
    scoped.getDuration("validation-timeout").ifPresent(builder::validationTimeout);
    scoped.getString("connection-test-query").ifPresent(builder::connectionTestQuery);
    scoped.getBoolean("auto-commit").ifPresent(builder::autoCommit);
    builder.forbidSelectStar(
        scoped.getBoolean("forbid-select-star").orElse(writerConfig.forbidSelectStar));
    builder.readOnly(true);
    return builder.build();
  }

  /**
   * Returns the configured JDBC URL.
   *
   * @return The JDBC URL.
   */
  public String jdbcUrl() {
    return jdbcUrl;
  }

  /**
   * Returns the configured pool name.
   *
   * @return The pool name.
   */
  public String poolName() {
    return poolName;
  }

  /**
   * Returns the maximum connection pool size.
   *
   * @return Maximum pool size.
   */
  public int maximumPoolSize() {
    return maximumPoolSize;
  }

  /**
   * Returns the configured connection acquisition timeout.
   *
   * @return Connection timeout.
   */
  public Duration connectionTimeout() {
    return connectionTimeout;
  }

  /**
   * Returns the configured connection validation timeout.
   *
   * @return Validation timeout.
   */
  public Duration validationTimeout() {
    return validationTimeout;
  }

  /**
   * Returns whether top-level {@code SELECT *} queries are rejected by default.
   *
   * @return {@code true} if {@code SELECT *} queries are forbidden.
   */
  public boolean forbidSelectStar() {
    return forbidSelectStar;
  }

  /**
   * Returns immutable custom driver/datasource properties.
   *
   * @return Custom properties map.
   */
  public Map<String, String> dataSourceProperties() {
    return dataSourceProperties;
  }

  HikariConfig toHikariConfig() {
    return toHikariConfig(readOnly);
  }

  HikariConfig toHikariConfig(boolean forceReadOnly) {
    HikariConfig hikari = new HikariConfig();
    hikari.setJdbcUrl(jdbcUrl);
    if (username != null) {
      hikari.setUsername(username);
    }
    if (password != null) {
      hikari.setPassword(password);
    }
    if (driverClassName != null) {
      hikari.setDriverClassName(driverClassName);
    }
    hikari.setPoolName(poolName);
    hikari.setMaximumPoolSize(maximumPoolSize);
    if (minimumIdle >= 0) {
      hikari.setMinimumIdle(minimumIdle);
    }
    hikari.setConnectionTimeout(connectionTimeout.toMillis());
    hikari.setIdleTimeout(idleTimeout.toMillis());
    hikari.setMaxLifetime(maxLifetime.toMillis());
    hikari.setLeakDetectionThreshold(leakDetectionThreshold.toMillis());
    hikari.setValidationTimeout(validationTimeout.toMillis());
    if (connectionTestQuery != null) {
      hikari.setConnectionTestQuery(connectionTestQuery);
    }
    hikari.setAutoCommit(autoCommit);
    hikari.setReadOnly(readOnly || forceReadOnly);
    dataSourceProperties.forEach(hikari::addDataSourceProperty);
    return hikari;
  }

  /** Fluent builder for {@link DatabaseConfig}. */
  public static final class Builder {

    private final String jdbcUrl;
    private @Nullable String username;
    private @Nullable String password;
    private @Nullable String driverClassName;
    private String poolName = "kestrel-db";
    private int maximumPoolSize = 10;
    private int minimumIdle = -1;
    private Duration connectionTimeout = Duration.ofSeconds(5);
    private Duration idleTimeout = Duration.ofMinutes(10);
    private Duration maxLifetime = Duration.ofMinutes(30);
    private Duration leakDetectionThreshold = Duration.ZERO;
    private Duration validationTimeout = Duration.ofSeconds(3);
    private @Nullable String connectionTestQuery;
    private boolean autoCommit = true;
    private boolean readOnly;
    private boolean forbidSelectStar = true;
    private final Map<String, String> dataSourceProperties = new LinkedHashMap<>();

    private Builder(String jdbcUrl) {
      Objects.requireNonNull(jdbcUrl, "jdbcUrl must not be null");
      if (jdbcUrl.isBlank()) {
        throw new IllegalArgumentException("jdbcUrl must not be blank");
      }
      this.jdbcUrl = jdbcUrl;
    }

    /**
     * Sets the database username.
     *
     * @param username Database username.
     * @return This builder.
     */
    public Builder username(String username) {
      this.username = username;
      return this;
    }

    /**
     * Sets the database password.
     *
     * @param password Database password.
     * @return This builder.
     */
    public Builder password(String password) {
      this.password = password;
      return this;
    }

    /**
     * Sets an explicit JDBC driver class name.
     *
     * @param driverClassName Fully qualified JDBC driver class name.
     * @return This builder.
     */
    public Builder driverClassName(String driverClassName) {
      this.driverClassName = driverClassName;
      return this;
    }

    /**
     * Sets the logical pool name for diagnostics and health checks.
     *
     * @param poolName Non-blank pool name.
     * @return This builder.
     */
    public Builder poolName(String poolName) {
      Objects.requireNonNull(poolName, "poolName must not be null");
      if (poolName.isBlank()) {
        throw new IllegalArgumentException("poolName must not be blank");
      }
      this.poolName = poolName;
      return this;
    }

    /**
     * Sets the maximum number of connections in the pool.
     *
     * @param maximumPoolSize Strictly positive pool size.
     * @return This builder.
     */
    public Builder maximumPoolSize(int maximumPoolSize) {
      if (maximumPoolSize <= 0) {
        throw new IllegalArgumentException("maximumPoolSize must be positive: " + maximumPoolSize);
      }
      this.maximumPoolSize = maximumPoolSize;
      return this;
    }

    /**
     * Sets the minimum number of idle connections maintained in the pool.
     *
     * @param minimumIdle Non-negative idle connection count.
     * @return This builder.
     */
    public Builder minimumIdle(int minimumIdle) {
      if (minimumIdle < 0) {
        throw new IllegalArgumentException("minimumIdle must be non-negative: " + minimumIdle);
      }
      this.minimumIdle = minimumIdle;
      return this;
    }

    /**
     * Sets the maximum time a virtual thread waits for a pooled connection.
     *
     * @param connectionTimeout Strictly positive timeout.
     * @return This builder.
     */
    public Builder connectionTimeout(Duration connectionTimeout) {
      this.connectionTimeout = requirePositive(connectionTimeout, "connectionTimeout");
      return this;
    }

    /**
     * Sets the maximum time an idle connection remains in the pool.
     *
     * @param idleTimeout Non-negative idle timeout.
     * @return This builder.
     */
    public Builder idleTimeout(Duration idleTimeout) {
      this.idleTimeout = requireNonNegative(idleTimeout, "idleTimeout");
      return this;
    }

    /**
     * Sets the maximum lifetime of a pooled connection.
     *
     * @param maxLifetime Non-negative max lifetime.
     * @return This builder.
     */
    public Builder maxLifetime(Duration maxLifetime) {
      this.maxLifetime = requireNonNegative(maxLifetime, "maxLifetime");
      return this;
    }

    /**
     * Sets the threshold after which an unclosed connection lease logs a leak warning.
     *
     * @param leakDetectionThreshold Non-negative threshold ({@link Duration#ZERO} disables).
     * @return This builder.
     */
    public Builder leakDetectionThreshold(Duration leakDetectionThreshold) {
      this.leakDetectionThreshold =
          requireNonNegative(leakDetectionThreshold, "leakDetectionThreshold");
      return this;
    }

    /**
     * Sets the timeout for connection liveness validation.
     *
     * @param validationTimeout Strictly positive timeout.
     * @return This builder.
     */
    public Builder validationTimeout(Duration validationTimeout) {
      this.validationTimeout = requirePositive(validationTimeout, "validationTimeout");
      return this;
    }

    /**
     * Sets an optional SQL validation query.
     *
     * @param connectionTestQuery Validation SQL query.
     * @return This builder.
     */
    public Builder connectionTestQuery(String connectionTestQuery) {
      this.connectionTestQuery = connectionTestQuery;
      return this;
    }

    /**
     * Sets the default auto-commit mode for connections outside explicit transactions.
     *
     * @param autoCommit Auto-commit flag.
     * @return This builder.
     */
    public Builder autoCommit(boolean autoCommit) {
      this.autoCommit = autoCommit;
      return this;
    }

    /**
     * Sets whether connections default to read-only mode.
     *
     * @param readOnly Read-only flag.
     * @return This builder.
     */
    public Builder readOnly(boolean readOnly) {
      this.readOnly = readOnly;
      return this;
    }

    /**
     * Configures whether top-level {@code SELECT *} queries are rejected. Enabled by default.
     *
     * @param forbidSelectStar {@code true} to reject {@code SELECT *}.
     * @return This builder.
     */
    public Builder forbidSelectStar(boolean forbidSelectStar) {
      this.forbidSelectStar = forbidSelectStar;
      return this;
    }

    /**
     * Allows top-level {@code SELECT *} queries (disables {@link #forbidSelectStar(boolean)}).
     *
     * @return This builder.
     */
    public Builder allowSelectStar() {
      this.forbidSelectStar = false;
      return this;
    }

    /**
     * Adds a driver-specific DataSource property.
     *
     * @param key Property name.
     * @param value Property value.
     * @return This builder.
     */
    public Builder dataSourceProperty(String key, String value) {
      Objects.requireNonNull(key, "property key must not be null");
      Objects.requireNonNull(value, "property value must not be null");
      this.dataSourceProperties.put(key, value);
      return this;
    }

    /**
     * Builds the immutable {@link DatabaseConfig}.
     *
     * @return The built {@link DatabaseConfig}.
     */
    public DatabaseConfig build() {
      return new DatabaseConfig(this);
    }

    private static Duration requirePositive(Duration value, String name) {
      Objects.requireNonNull(value, name + " must not be null");
      if (value.isZero() || value.isNegative()) {
        throw new IllegalArgumentException(name + " must be positive: " + value);
      }
      return value;
    }

    private static Duration requireNonNegative(Duration value, String name) {
      Objects.requireNonNull(value, name + " must not be null");
      if (value.isNegative()) {
        throw new IllegalArgumentException(name + " must be non-negative: " + value);
      }
      return value;
    }
  }
}
