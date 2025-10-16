package io.kestrel;

import java.io.IOException;
import java.io.InputStream;
import java.util.Optional;
import java.util.Properties;

/**
 * Default implementation of {@link Config} that loads properties from 'application.properties',
 * environment variables, and system properties.
 */
public class DefaultConfig implements Config {

  private final Properties properties = new Properties();

  public DefaultConfig() {
    // 1. Load from classpath
    try (InputStream is =
        Thread.currentThread()
            .getContextClassLoader()
            .getResourceAsStream("application.properties")) {
      if (is != null) {
        properties.load(is);
      }
    } catch (IOException e) {
      // Ignore
    }
  }

  @Override
  public Optional<String> getString(String key) {
    // Priority: System > Env > Properties
    String value = System.getProperty(key);
    if (value == null) {
      value = System.getenv(key.replace(".", "_").toUpperCase());
    }
    if (value == null) {
      value = properties.getProperty(key);
    }
    return Optional.ofNullable(value);
  }

  @Override
  public Optional<Integer> getInt(String key) {
    return getString(key).map(Integer::parseInt);
  }

  @Override
  public Optional<Long> getLong(String key) {
    return getString(key).map(Long::parseLong);
  }
}
