package io.kestrel;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import io.kestrel.exception.ConfigException;

/**
 * Service Provider Interface (SPI) for accessing configuration values with zero-reflection typed
 * conversions, live refresh subscriptions, and record binding.
 */
@FunctionalInterface
public interface Config {

  /** Handle returned when subscribing to configuration changes so listeners can unsubscribe. */
  @FunctionalInterface
  interface Subscription extends AutoCloseable {

    /** Unregisters the associated configuration change listener. */
    @Override
    void close();
  }

  /**
   * Returns the discovery priority used by {@link #load()} when multiple {@link Config} service
   * providers are on the classpath. Higher values take precedence.
   *
   * @return The provider priority (defaults to {@code 0}).
   */
  default int priority() {
    return 0;
  }

  /**
   * Registers a listener notified when a backing configuration reload completes. Static
   * implementations return a no-op subscription.
   *
   * @param listener Callback receiving the refreshed {@link Config} snapshot.
   * @return A {@link Subscription} that unregisters {@code listener} when closed.
   */
  default Subscription onChange(Consumer<Config> listener) {
    Objects.requireNonNull(listener, "listener must not be null");
    return () -> {};
  }

  /**
   * Gets a configuration value as a String.
   *
   * @param key The configuration key.
   * @return An Optional containing the value, or empty if not found.
   */
  Optional<String> getString(String key);

  /**
   * Gets a configuration value as an Integer.
   *
   * @param key The configuration key.
   * @return An Optional containing the parsed integer, or empty if not found.
   * @throws ConfigException if the configured value is not a valid integer.
   */
  default Optional<Integer> getInt(String key) {
    return getString(key).map(val -> parseInt(key, val));
  }

  /**
   * Gets a configuration value as a Long.
   *
   * @param key The configuration key.
   * @return An Optional containing the parsed long, or empty if not found.
   * @throws ConfigException if the configured value is not a valid long.
   */
  default Optional<Long> getLong(String key) {
    return getString(key).map(val -> parseLong(key, val));
  }

  /**
   * Gets a configuration value as a Double.
   *
   * @param key The configuration key.
   * @return An Optional containing the parsed double, or empty if not found.
   * @throws ConfigException if the configured value is not a valid double.
   */
  default Optional<Double> getDouble(String key) {
    return getString(key).map(val -> parseDouble(key, val));
  }

  /**
   * Gets a configuration value as a Boolean (strict case-insensitive {@code "true"} or {@code
   * "false"}).
   *
   * @param key The configuration key.
   * @return An Optional containing the parsed boolean, or empty if not found.
   * @throws ConfigException if the configured value is neither {@code "true"} nor {@code "false"}.
   */
  default Optional<Boolean> getBoolean(String key) {
    return getString(key).map(val -> parseBoolean(key, val));
  }

  /**
   * Gets a configuration value as a {@link Duration}. Supports ISO-8601 strings (e.g., {@code
   * PT5S}) and human-readable suffixes ({@code ms}, {@code s}, {@code m}, {@code h}, {@code d}).
   *
   * @param key The configuration key.
   * @return An Optional containing the parsed duration, or empty if not found.
   * @throws ConfigException if the configured value cannot be parsed as a duration.
   */
  default Optional<Duration> getDuration(String key) {
    return getString(key).map(val -> parseDuration(key, val));
  }

  /**
   * Gets a comma-separated configuration value as an immutable list of trimmed non-empty strings.
   *
   * @param key The configuration key.
   * @return An Optional containing the parsed list, or empty if not found.
   */
  default Optional<List<String>> getList(String key) {
    return getString(key).map(Config::parseList);
  }

  /**
   * Returns a scoped {@link Config} view whose lookups automatically prepend {@code prefix + "."}.
   *
   * @param prefix The key prefix (e.g., {@code "app.db"}).
   * @return A prefixed {@link Config} view.
   */
  default Config prefixed(String prefix) {
    Objects.requireNonNull(prefix, "prefix must not be null");
    String normalized = prefix.trim();
    if (normalized.isEmpty()) {
      return this;
    }
    String base = normalized.endsWith(".") ? normalized : normalized + ".";
    Config parent = this;
    return new Config() {
      @Override
      public Optional<String> getString(String key) {
        return parent.getString(base + Objects.requireNonNull(key, "key must not be null"));
      }

      @Override
      public Optional<List<String>> getList(String key) {
        return parent.getList(base + Objects.requireNonNull(key, "key must not be null"));
      }

      @Override
      public Subscription onChange(Consumer<Config> listener) {
        Objects.requireNonNull(listener, "listener must not be null");
        return parent.onChange(updated -> listener.accept(updated.prefixed(normalized)));
      }
    };
  }

  /**
   * Binds a typed configuration object under {@code prefix} using an explicit {@link ConfigReader}.
   *
   * @param prefix The configuration key prefix.
   * @param reader The zero-reflection reader function.
   * @param <T> The bound target type.
   * @return The bound configuration instance.
   */
  default <T> T read(String prefix, ConfigReader<T> reader) {
    Objects.requireNonNull(prefix, "prefix must not be null");
    Objects.requireNonNull(reader, "reader must not be null");
    return reader.read(this, prefix);
  }

  /**
   * Binds a typed configuration record eagerly and keeps it updated atomically when this {@link
   * Config} refreshes. If a reload produces invalid configuration, the previous valid snapshot is
   * preserved.
   *
   * @param prefix The configuration key prefix.
   * @param reader The zero-reflection reader function.
   * @param <T> The bound target type.
   * @return A live {@link ConfigRef} holding the latest valid configuration snapshot.
   */
  default <T> ConfigRef<T> watch(String prefix, ConfigReader<T> reader) {
    Objects.requireNonNull(prefix, "prefix must not be null");
    Objects.requireNonNull(reader, "reader must not be null");
    T initial = read(prefix, reader);
    AtomicReference<T> current = new AtomicReference<>(initial);
    CopyOnWriteArrayList<Consumer<T>> listeners = new CopyOnWriteArrayList<>();
    Subscription subscription =
        onChange(
            updated -> {
              T next;
              try {
                next = updated.read(prefix, reader);
              } catch (RuntimeException e) {
                System.getLogger(Config.class.getName())
                    .log(
                        System.Logger.Level.WARNING,
                        "Failed to re-bind configuration prefix '"
                            + prefix
                            + "'; keeping previous value",
                        e);
                return;
              }
              T prev = current.getAndSet(next);
              if (!Objects.equals(prev, next)) {
                for (Consumer<T> listener : listeners) {
                  listener.accept(next);
                }
              }
            });
    return new ConfigRef<>() {
      @Override
      public T get() {
        return current.get();
      }

      @Override
      public Subscription onUpdate(Consumer<T> listener) {
        Objects.requireNonNull(listener, "listener must not be null");
        listeners.add(listener);
        return () -> listeners.remove(listener);
      }

      @Override
      public void close() {
        subscription.close();
        listeners.clear();
      }
    };
  }

  /**
   * Discovers and loads the highest-priority {@link Config} provider via {@link ServiceLoader},
   * falling back to {@link NoOpConfig} if none is registered.
   *
   * @return The loaded {@link Config} instance.
   */
  static Config load() {
    return ServiceLoader.load(Config.class).stream()
        .map(ServiceLoader.Provider::get)
        .max(Comparator.comparingInt(Config::priority))
        .orElseGet(NoOpConfig::new);
  }

  /**
   * Creates an immutable in-memory {@link Config} backed by the given key/value map.
   *
   * @param values The configuration entries.
   * @return A {@link Config} reading directly from a defensive copy of {@code values}.
   */
  static Config fromMap(Map<String, String> values) {
    Objects.requireNonNull(values, "values must not be null");
    Map<String, String> copy = Map.copyOf(values);
    return key ->
        Optional.ofNullable(copy.get(Objects.requireNonNull(key, "key must not be null")));
  }

  private static Integer parseInt(String key, String raw) {
    try {
      return Integer.valueOf(raw.trim());
    } catch (NumberFormatException e) {
      throw new ConfigException(
          "Invalid integer value '" + raw + "' for configuration key '" + key + "'", e);
    }
  }

  private static Long parseLong(String key, String raw) {
    try {
      return Long.valueOf(raw.trim());
    } catch (NumberFormatException e) {
      throw new ConfigException(
          "Invalid long value '" + raw + "' for configuration key '" + key + "'", e);
    }
  }

  private static Double parseDouble(String key, String raw) {
    try {
      return Double.valueOf(raw.trim());
    } catch (NumberFormatException e) {
      throw new ConfigException(
          "Invalid double value '" + raw + "' for configuration key '" + key + "'", e);
    }
  }

  private static Boolean parseBoolean(String key, String raw) {
    String normalized = raw.trim().toLowerCase(Locale.ROOT);
    if ("true".equals(normalized)) {
      return Boolean.TRUE;
    }
    if ("false".equals(normalized)) {
      return Boolean.FALSE;
    }
    throw new ConfigException(
        "Invalid boolean value '" + raw + "' for configuration key '" + key + "'");
  }

  private static Duration parseDuration(String key, String raw) {
    String trimmed = raw.trim();
    if (trimmed.isEmpty()) {
      throw new ConfigException("Configuration key '" + key + "' has a blank duration value");
    }
    try {
      String upper = trimmed.toUpperCase(Locale.ROOT);
      if (upper.startsWith("PT") || upper.startsWith("P")) {
        return Duration.parse(upper);
      }
      return parseShorthandDuration(trimmed, upper);
    } catch (RuntimeException e) {
      throw new ConfigException(
          "Invalid duration value '" + raw + "' for configuration key '" + key + "'", e);
    }
  }

  private static Duration parseShorthandDuration(String trimmed, String upper) {
    if (upper.endsWith("MS")) {
      return Duration.ofMillis(Long.parseLong(trimmed.substring(0, trimmed.length() - 2).trim()));
    }
    char unit = upper.charAt(upper.length() - 1);
    long amount = Long.parseLong(trimmed.substring(0, trimmed.length() - 1).trim());
    return switch (unit) {
      case 'S' -> Duration.ofSeconds(amount);
      case 'M' -> Duration.ofMinutes(amount);
      case 'H' -> Duration.ofHours(amount);
      case 'D' -> Duration.ofDays(amount);
      default -> throw new IllegalArgumentException("Unsupported duration unit: " + unit);
    };
  }

  private static List<String> parseList(String raw) {
    if (raw.isBlank()) {
      return List.of();
    }
    String[] parts = raw.split(",");
    List<String> items = new ArrayList<>(parts.length);
    for (String part : parts) {
      String trimmed = part.trim();
      if (!trimmed.isEmpty()) {
        items.add(trimmed);
      }
    }
    return List.copyOf(items);
  }
}
