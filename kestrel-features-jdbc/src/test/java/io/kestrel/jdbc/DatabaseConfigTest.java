package io.kestrel.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;

import io.kestrel.Config;
import io.kestrel.exception.ConfigException;

import org.junit.jupiter.api.Test;

class DatabaseConfigTest {

  @Test
  void buildsWithDefaultsAndCustomProperties() {
    DatabaseConfig config =
        DatabaseConfig.builder("jdbc:h2:mem:cfg_test;DB_CLOSE_DELAY=-1")
            .username("sa")
            .password("")
            .driverClassName("org.h2.Driver")
            .poolName("orders-pool")
            .maximumPoolSize(8)
            .minimumIdle(2)
            .connectionTimeout(Duration.ofSeconds(4))
            .idleTimeout(Duration.ofMinutes(5))
            .maxLifetime(Duration.ofMinutes(20))
            .leakDetectionThreshold(Duration.ofSeconds(10))
            .validationTimeout(Duration.ofSeconds(2))
            .connectionTestQuery("SELECT 1")
            .autoCommit(false)
            .readOnly(true)
            .dataSourceProperty("cachePrepStmts", "true")
            .build();

    assertThat(config.jdbcUrl()).isEqualTo("jdbc:h2:mem:cfg_test;DB_CLOSE_DELAY=-1");
    assertThat(config.poolName()).isEqualTo("orders-pool");
    assertThat(config.maximumPoolSize()).isEqualTo(8);
    assertThat(config.connectionTimeout()).isEqualTo(Duration.ofSeconds(4));
    assertThat(config.validationTimeout()).isEqualTo(Duration.ofSeconds(2));
    assertThat(config.dataSourceProperties()).containsEntry("cachePrepStmts", "true");

    var hikari = config.toHikariConfig();
    assertThat(hikari.getPoolName()).isEqualTo("orders-pool");
    assertThat(hikari.getUsername()).isEqualTo("sa");
    assertThat(hikari.getPassword()).isEmpty();
    assertThat(hikari.getDriverClassName()).isEqualTo("org.h2.Driver");
    assertThat(hikari.getMaximumPoolSize()).isEqualTo(8);
    assertThat(hikari.getMinimumIdle()).isEqualTo(2);
    assertThat(hikari.getConnectionTimeout()).isEqualTo(4000L);
    assertThat(hikari.getIdleTimeout()).isEqualTo(300_000L);
    assertThat(hikari.getMaxLifetime()).isEqualTo(1_200_000L);
    assertThat(hikari.getLeakDetectionThreshold()).isEqualTo(10_000L);
    assertThat(hikari.getValidationTimeout()).isEqualTo(2_000L);
    assertThat(hikari.isAutoCommit()).isFalse();
    assertThat(hikari.isReadOnly()).isTrue();
    assertThat(hikari.getConnectionTestQuery()).isEqualTo("SELECT 1");
    assertThat(hikari.getDataSourceProperties()).containsEntry("cachePrepStmts", "true");

    var defaultHikari =
        DatabaseConfig.builder("jdbc:h2:mem:cfg_def;DB_CLOSE_DELAY=-1").build().toHikariConfig();
    assertThat(defaultHikari.getMinimumIdle()).isEqualTo(-1);
    assertThat(defaultHikari.getUsername()).isNull();
    assertThat(defaultHikari.getPassword()).isNull();
    assertThat(defaultHikari.getDriverClassName()).isNull();
  }

  @Test
  void readsFromKestrelConfig() {
    Map<String, String> values =
        Map.ofEntries(
            Map.entry("db.url", "jdbc:h2:mem:cfg_read;DB_CLOSE_DELAY=-1"),
            Map.entry("db.username", "kestrel"),
            Map.entry("db.password", "secret"),
            Map.entry("db.driver-class-name", "org.h2.Driver"),
            Map.entry("db.pool-name", "cfg-pool"),
            Map.entry("db.max-pool-size", "6"),
            Map.entry("db.min-idle", "1"),
            Map.entry("db.connection-timeout", "PT3S"),
            Map.entry("db.idle-timeout", "PT2M"),
            Map.entry("db.max-lifetime", "PT10M"),
            Map.entry("db.leak-detection-threshold", "PT15S"),
            Map.entry("db.validation-timeout", "PT2S"),
            Map.entry("db.connection-test-query", "SELECT 1"),
            Map.entry("db.auto-commit", "false"),
            Map.entry("db.read-only", "true"));
    Config config = key -> java.util.Optional.ofNullable(values.get(key));

    DatabaseConfig dbConfig = DatabaseConfig.fromConfig(config, "db");

    assertThat(dbConfig.jdbcUrl()).isEqualTo("jdbc:h2:mem:cfg_read;DB_CLOSE_DELAY=-1");
    assertThat(dbConfig.poolName()).isEqualTo("cfg-pool");
    assertThat(dbConfig.maximumPoolSize()).isEqualTo(6);
    assertThat(dbConfig.connectionTimeout()).isEqualTo(Duration.ofSeconds(3));
    assertThat(dbConfig.validationTimeout()).isEqualTo(Duration.ofSeconds(2));

    var hikari = dbConfig.toHikariConfig();
    assertThat(hikari.getUsername()).isEqualTo("kestrel");
    assertThat(hikari.getPassword()).isEqualTo("secret");
    assertThat(hikari.getDriverClassName()).isEqualTo("org.h2.Driver");
    assertThat(hikari.getMinimumIdle()).isEqualTo(1);
    assertThat(hikari.getIdleTimeout()).isEqualTo(120_000L);
    assertThat(hikari.getMaxLifetime()).isEqualTo(600_000L);
    assertThat(hikari.getLeakDetectionThreshold()).isEqualTo(15_000L);
    assertThat(hikari.getConnectionTestQuery()).isEqualTo("SELECT 1");
    assertThat(hikari.isAutoCommit()).isFalse();
    assertThat(hikari.isReadOnly()).isTrue();
  }

  @Test
  void rejectsInvalidArguments() {
    Config emptyConfig = key -> java.util.Optional.empty();
    assertThatThrownBy(() -> DatabaseConfig.fromConfig(emptyConfig, "db"))
        .isInstanceOf(ConfigException.class)
        .hasMessageContaining("db.url");
    Config blankUrlConfig =
        key -> "db.url".equals(key) ? java.util.Optional.of("   ") : java.util.Optional.empty();
    assertThatThrownBy(() -> DatabaseConfig.fromConfig(blankUrlConfig, "db"))
        .isInstanceOf(ConfigException.class)
        .hasMessageContaining("db.url");

    assertThatThrownBy(() -> DatabaseConfig.builder("  "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> DatabaseConfig.builder("jdbc:h2:mem:x").poolName(" "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> DatabaseConfig.builder("jdbc:h2:mem:x").maximumPoolSize(0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> DatabaseConfig.builder("jdbc:h2:mem:x").minimumIdle(-1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> DatabaseConfig.builder("jdbc:h2:mem:x").connectionTimeout(Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> DatabaseConfig.builder("jdbc:h2:mem:x").idleTimeout(Duration.ofSeconds(-1)))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
