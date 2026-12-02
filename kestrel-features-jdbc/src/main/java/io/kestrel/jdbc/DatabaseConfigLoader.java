package io.kestrel.jdbc;

import java.util.Objects;

import io.kestrel.Config;
import io.kestrel.exception.ConfigException;

import org.jspecify.annotations.Nullable;

/** Zero-reflection {@link Config} binder for {@link DatabaseConfig}. */
final class DatabaseConfigLoader {

  private DatabaseConfigLoader() {}

  static DatabaseConfig fromConfig(Config config, String prefix) {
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
    DatabaseConfig.Builder builder = DatabaseConfig.builder(url);
    scoped.getString("username").ifPresent(builder::username);
    scoped.getString("password").ifPresent(builder::password);
    scoped.getString("driver-class-name").ifPresent(builder::driverClassName);
    scoped.getString("pool-name").ifPresent(builder::poolName);
    applyPoolAndTimeoutSettings(scoped, builder);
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
    DatabaseConfig.Builder builder = DatabaseConfig.builder(readerUrl);
    String effectiveUser = scoped.getString("username").orElse(writerConfig.username());
    if (effectiveUser != null) {
      builder.username(effectiveUser);
    }
    String effectivePass = scoped.getString("password").orElse(writerConfig.password());
    if (effectivePass != null) {
      builder.password(effectivePass);
    }
    String effectiveDriver =
        scoped.getString("driver-class-name").orElse(writerConfig.driverClassName());
    if (effectiveDriver != null) {
      builder.driverClassName(effectiveDriver);
    }
    builder.poolName(scoped.getString("pool-name").orElse(writerConfig.poolName() + "-reader"));
    applyPoolAndTimeoutSettings(scoped, builder);
    builder.forbidSelectStar(
        scoped.getBoolean("forbid-select-star").orElse(writerConfig.forbidSelectStar()));
    builder.readOnly(true);
    return builder.build();
  }

  private static void applyPoolAndTimeoutSettings(Config scoped, DatabaseConfig.Builder builder) {
    scoped.getInt("max-pool-size").ifPresent(builder::maximumPoolSize);
    scoped.getInt("min-idle").ifPresent(builder::minimumIdle);
    scoped.getDuration("connection-timeout").ifPresent(builder::connectionTimeout);
    scoped.getDuration("idle-timeout").ifPresent(builder::idleTimeout);
    scoped.getDuration("max-lifetime").ifPresent(builder::maxLifetime);
    scoped.getDuration("leak-detection-threshold").ifPresent(builder::leakDetectionThreshold);
    scoped.getDuration("validation-timeout").ifPresent(builder::validationTimeout);
    scoped.getString("connection-test-query").ifPresent(builder::connectionTestQuery);
    scoped.getBoolean("auto-commit").ifPresent(builder::autoCommit);
  }
}
