package io.kestrel;

import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.function.Function;

/**
 * Default implementation of {@link Config} resolving values across layered configuration sources.
 *
 * <p>Resolution precedence (highest to lowest):
 *
 * <ol>
 *   <li>System properties ({@code -Dkey=value})
 *   <li>Environment variables ({@code .} and {@code -} normalized to {@code _} in uppercase)
 *   <li>Profile-specific classpath properties ({@code application-{profile}.properties})
 *   <li>Base classpath properties ({@code application.properties})
 * </ol>
 */
public class DefaultConfig implements Config {

  private final Properties properties = new Properties();
  private final Function<String, String> systemPropertyLookup;
  private final Function<String, String> envLookup;

  /** Creates a {@link DefaultConfig} backed by JVM system properties, environment, and TCCL. */
  public DefaultConfig() {
    this(System::getProperty, System::getenv, Thread.currentThread().getContextClassLoader());
  }

  DefaultConfig(
      Function<String, String> systemPropertyLookup,
      Function<String, String> envLookup,
      ClassLoader classLoader) {
    this.systemPropertyLookup =
        Objects.requireNonNull(systemPropertyLookup, "systemPropertyLookup must not be null");
    this.envLookup = Objects.requireNonNull(envLookup, "envLookup must not be null");
    loadPropertiesFile(classLoader, "application.properties");
    loadActiveProfiles(classLoader);
  }

  @Override
  public Optional<String> getString(String key) {
    Objects.requireNonNull(key, "key must not be null");
    String value = systemPropertyLookup.apply(key);
    if (value == null) {
      value = envLookup.apply(toEnvKey(key));
    }
    if (value == null) {
      value = properties.getProperty(key);
    }
    return Optional.ofNullable(value);
  }

  private void loadActiveProfiles(ClassLoader classLoader) {
    String rawProfiles = resolveRawProfile();
    if (rawProfiles == null || rawProfiles.isBlank()) {
      return;
    }
    for (String entry : rawProfiles.split(",")) {
      String profile = entry.trim();
      if (!profile.isEmpty()) {
        loadPropertiesFile(classLoader, "application-" + profile + ".properties");
      }
    }
  }

  private String resolveRawProfile() {
    String value = systemPropertyLookup.apply(Defaults.PROFILE_KEY);
    if (value == null) {
      value = envLookup.apply(toEnvKey(Defaults.PROFILE_KEY));
    }
    if (value == null) {
      value = properties.getProperty(Defaults.PROFILE_KEY);
    }
    return value;
  }

  private void loadPropertiesFile(ClassLoader classLoader, String resourceName) {
    if (classLoader == null) {
      return;
    }
    try (InputStream is = classLoader.getResourceAsStream(resourceName)) {
      if (is != null) {
        properties.load(is);
      }
    } catch (IOException e) {
      // Ignore unreadable properties file and keep previously loaded configuration
    }
  }

  private static String toEnvKey(String key) {
    return key.replace('.', '_').replace('-', '_').toUpperCase(Locale.ROOT);
  }
}
