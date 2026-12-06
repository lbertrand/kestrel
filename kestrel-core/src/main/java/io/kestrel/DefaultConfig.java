package io.kestrel;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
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

  private final Map<String, String> properties;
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
    Properties loaded = new Properties();
    loadPropertiesFile(classLoader, "application.properties", loaded);
    loadActiveProfiles(classLoader, loaded);
    Map<String, String> immutable = new HashMap<>(loaded.size());
    for (String name : loaded.stringPropertyNames()) {
      immutable.put(name, loaded.getProperty(name));
    }
    this.properties = Map.copyOf(immutable);
  }

  @Override
  public Optional<String> getString(String key) {
    Objects.requireNonNull(key, "key must not be null");
    String value = systemPropertyLookup.apply(key);
    if (value == null) {
      value = envLookup.apply(toEnvKey(key));
    }
    if (value == null) {
      value = properties.get(key);
    }
    return Optional.ofNullable(value);
  }

  private void loadActiveProfiles(ClassLoader classLoader, Properties loaded) {
    String rawProfiles = resolveRawProfile(loaded);
    if (rawProfiles == null || rawProfiles.isBlank()) {
      return;
    }
    for (String entry : rawProfiles.split(",", -1)) {
      String profile = entry.trim();
      if (!profile.isEmpty()) {
        loadPropertiesFile(classLoader, "application-" + profile + ".properties", loaded);
      }
    }
  }

  private String resolveRawProfile(Properties loaded) {
    String value = systemPropertyLookup.apply(Defaults.PROFILE_KEY);
    if (value == null) {
      value = envLookup.apply(toEnvKey(Defaults.PROFILE_KEY));
    }
    if (value == null) {
      value = loaded.getProperty(Defaults.PROFILE_KEY);
    }
    return value;
  }

  private static void loadPropertiesFile(
      ClassLoader classLoader, String resourceName, Properties target) {
    if (classLoader == null) {
      return;
    }
    try (InputStream is = classLoader.getResourceAsStream(resourceName)) {
      if (is != null) {
        target.load(is);
      }
    } catch (IOException e) {
      // Ignore unreadable properties file and keep previously loaded configuration
    }
  }

  private static String toEnvKey(String key) {
    int len = key.length();
    char[] chars = new char[len];
    for (int i = 0; i < len; i++) {
      char c = key.charAt(i);
      if (c == '.' || c == '-') {
        chars[i] = '_';
      } else if (c >= 'a' && c <= 'z') {
        chars[i] = (char) (c - ('a' - 'A'));
      } else {
        chars[i] = Character.toUpperCase(c);
      }
    }
    return new String(chars);
  }
}
