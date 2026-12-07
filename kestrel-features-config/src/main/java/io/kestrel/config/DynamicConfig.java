package io.kestrel.config;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import io.kestrel.Config;
import io.kestrel.Defaults;
import io.kestrel.exception.ConfigException;

import io.helidon.config.ConfigSources;
import org.jspecify.annotations.Nullable;

/**
 * Library-agnostic dynamic {@link Config} implementation supporting external files, directories,
 * YAML/properties sources, and live reloading without application restarts.
 *
 * <p>Backed internally by Helidon Config while exposing zero Helidon types on the Kestrel API.
 * Enable explicitly via {@link #create()}, {@link #builder()}, or {@code @ConfigSource} in AOT
 * mode.
 */
public final class DynamicConfig implements Config, AutoCloseable {

  /** Configuration key specifying comma-separated external config file or directory paths. */
  public static final String LOCATION_KEY = "kestrel.config.location";

  /** Configuration key specifying the polling interval for external reloadable config sources. */
  public static final String POLL_INTERVAL_KEY = "kestrel.config.poll-interval";

  private final AtomicReference<SnapshotState> current;
  private final Supplier<io.helidon.config.Config> snapshotSupplier;
  private final @Nullable Function<String, String> systemPropertyLookup;
  private final @Nullable Function<String, String> envLookup;
  private final CopyOnWriteArrayList<Consumer<Config>> listeners = new CopyOnWriteArrayList<>();
  private final List<Runnable> shutdownHooks;
  private final AtomicBoolean closed = new AtomicBoolean(false);

  /**
   * Creates a default {@link DynamicConfig} resolved from system properties, environment variables,
   * optional {@link #LOCATION_KEY} external paths, active profiles, and classpath config files.
   */
  public DynamicConfig() {
    this(createDefaultState(System::getProperty, System::getenv));
  }

  DynamicConfig(DynamicConfigState state) {
    this(
        state.helidonConfig(),
        state.snapshotSupplier(),
        state.systemPropertyLookup(),
        state.envLookup(),
        state.hooks());
  }

  private DynamicConfig(
      io.helidon.config.Config initialConfig,
      Supplier<io.helidon.config.Config> snapshotSupplier,
      @Nullable Function<String, String> systemPropertyLookup,
      @Nullable Function<String, String> envLookup,
      List<Runnable> shutdownHooks) {
    this.snapshotSupplier = snapshotSupplier;
    this.systemPropertyLookup = systemPropertyLookup;
    this.envLookup = envLookup;
    this.shutdownHooks = List.copyOf(shutdownHooks);
    SnapshotConfig initialSnapshot =
        new SnapshotConfig(initialConfig, systemPropertyLookup, envLookup);
    this.current =
        new AtomicReference<>(
            new SnapshotState(initialConfig, initialSnapshot, flatten(initialConfig)));
    initialConfig.onChange(this::applyUpdatedConfig);
  }

  /**
   * Creates a default {@link DynamicConfig} resolved from system properties, environment variables,
   * optional {@link #LOCATION_KEY} external paths, active profiles, and classpath config files.
   *
   * @return A ready-to-use default {@link DynamicConfig}.
   */
  public static DynamicConfig create() {
    return new DynamicConfig();
  }

  /**
   * Creates a fluent builder for programmatic construction of a {@link DynamicConfig}.
   *
   * @return A new {@link DynamicConfigBuilder}.
   */
  public static DynamicConfigBuilder builder() {
    return new DynamicConfigBuilder();
  }

  static DynamicConfig createDefault(
      Function<String, String> systemPropertyLookup, Function<String, String> envLookup) {
    return new DynamicConfig(createDefaultState(systemPropertyLookup, envLookup));
  }

  @Override
  public Optional<String> getString(String key) {
    Objects.requireNonNull(key, "key must not be null");
    return current.get().snapshot().getString(key);
  }

  @Override
  public Optional<List<String>> getList(String key) {
    Objects.requireNonNull(key, "key must not be null");
    return current.get().snapshot().getList(key);
  }

  private final java.util.concurrent.locks.ReentrantLock updateLock =
      new java.util.concurrent.locks.ReentrantLock();

  @Override
  public Subscription onChange(Consumer<Config> listener) {
    Objects.requireNonNull(listener, "listener must not be null");
    if (closed.get()) {
      return () -> {};
    }
    listeners.add(listener);
    if (closed.get()) {
      listeners.remove(listener);
      return () -> {};
    }
    return () -> listeners.remove(listener);
  }

  /**
   * Forces a synchronous reload check of underlying configuration sources and notifies listeners if
   * a new snapshot is produced.
   */
  public void reload() {
    if (closed.get()) {
      return;
    }
    updateLock.lock();
    try {
      if (closed.get()) {
        return;
      }
      applyUpdatedConfigLocked(snapshotSupplier.get());
    } catch (io.helidon.config.ConfigException ex) {
      throw new ConfigException("Failed to reload dynamic configuration", ex);
    } finally {
      updateLock.unlock();
    }
  }

  /** Stops active file watchers/polling strategies and releases change listeners. */
  @Override
  public void close() {
    if (!closed.compareAndSet(false, true)) {
      return;
    }
    listeners.clear();
    for (int i = shutdownHooks.size() - 1; i >= 0; i--) {
      try {
        shutdownHooks.get(i).run();
      } catch (RuntimeException e) {
        System.getLogger(DynamicConfig.class.getName())
            .log(System.Logger.Level.WARNING, "Error closing DynamicConfig resource", e);
      }
    }
  }

  private void applyUpdatedConfig(io.helidon.config.Config updated) {
    if (updated == null || closed.get()) {
      return;
    }
    updateLock.lock();
    try {
      applyUpdatedConfigLocked(updated);
    } finally {
      updateLock.unlock();
    }
  }

  private void applyUpdatedConfigLocked(io.helidon.config.Config updated) {
    if (updated == null || closed.get()) {
      return;
    }
    SnapshotConfig snapshot = new SnapshotConfig(updated, systemPropertyLookup, envLookup);
    Map<String, String> nextFlat = flatten(updated);
    SnapshotState nextState = new SnapshotState(updated, snapshot, nextFlat);
    SnapshotState previous =
        current.getAndUpdate(
            existing -> Objects.equals(existing.helidon(), updated) ? existing : nextState);
    if (Objects.equals(previous.helidon(), updated)
        || Objects.equals(previous.flatValues(), nextFlat)) {
      return;
    }
    for (Consumer<Config> listener : listeners) {
      try {
        listener.accept(snapshot);
      } catch (RuntimeException e) {
        System.getLogger(DynamicConfig.class.getName())
            .log(System.Logger.Level.WARNING, "DynamicConfig listener threw an exception", e);
      }
    }
  }

  private static DynamicConfigState createDefaultState(
      Function<String, String> sysProps, Function<String, String> env) {
    io.helidon.config.Config baseProbe = buildBaseClasspathProbe();
    DynamicConfigBuilder builder =
        new DynamicConfigBuilder().systemPropertyLookup(sysProps).envLookup(env);

    String rawPoll = resolveSetting(POLL_INTERVAL_KEY, sysProps, env, baseProbe);
    String rawLocation = resolveSetting(LOCATION_KEY, sysProps, env, baseProbe);
    configureRefreshStrategy(builder, rawPoll, rawLocation);
    addExternalLocations(builder, rawLocation);
    addProfileSources(builder, resolveSetting(Defaults.PROFILE_KEY, sysProps, env, baseProbe));
    addClasspathBundle(builder, "application");
    return builder.buildState();
  }

  private static io.helidon.config.Config buildBaseClasspathProbe() {
    try {
      return io.helidon.config.Config.builder()
          .disableSystemPropertiesSource()
          .disableEnvironmentVariablesSource()
          .sources(
              List.of(
                  ConfigSources.classpath("application.yaml").optional(),
                  ConfigSources.classpath("application.yml").optional(),
                  ConfigSources.classpath("application.properties").optional()))
          .build();
    } catch (io.helidon.config.ConfigException ex) {
      throw new ConfigException("Failed to load base classpath configuration", ex);
    }
  }

  private static void configureRefreshStrategy(
      DynamicConfigBuilder builder, @Nullable String rawPoll, @Nullable String rawLocation) {
    if (rawPoll != null && !rawPoll.isBlank()) {
      Duration pollInterval =
          Config.fromMap(Map.of(POLL_INTERVAL_KEY, rawPoll))
              .getDuration(POLL_INTERVAL_KEY)
              .orElseThrow();
      builder.pollEvery(pollInterval);
    } else if (rawLocation != null && !rawLocation.isBlank()) {
      builder.watchFiles();
    }
  }

  private static void addExternalLocations(
      DynamicConfigBuilder builder, @Nullable String rawLocation) {
    if (rawLocation == null || rawLocation.isBlank()) {
      return;
    }
    for (String entry : rawLocation.split(",", -1)) {
      String trimmed = entry.trim();
      if (!trimmed.isEmpty()) {
        Path path = Path.of(trimmed);
        if (Files.isDirectory(path)) {
          builder.directory(path);
        } else {
          builder.file(path);
        }
      }
    }
  }

  private static void addProfileSources(
      DynamicConfigBuilder builder, @Nullable String rawProfiles) {
    if (rawProfiles == null || rawProfiles.isBlank()) {
      return;
    }
    List<String> profiles =
        Arrays.stream(rawProfiles.split(",", -1))
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .toList();
    // Iterate in reverse so later comma-separated profiles take higher precedence
    for (int i = profiles.size() - 1; i >= 0; i--) {
      addClasspathBundle(builder, "application-" + profiles.get(i));
    }
  }

  private static void addClasspathBundle(DynamicConfigBuilder builder, String baseName) {
    builder.optionalClasspath(baseName + ".yaml");
    builder.optionalClasspath(baseName + ".yml");
    builder.optionalClasspath(baseName + ".properties");
  }

  private static @Nullable String resolveSetting(
      String key,
      @Nullable Function<String, String> sysProps,
      @Nullable Function<String, String> env,
      io.helidon.config.Config baseProbe) {
    String value = sysProps != null ? sysProps.apply(key) : null;
    if (value == null && env != null) {
      value = env.apply(toEnvKey(key));
    }
    if (value == null) {
      io.helidon.config.Config node = baseProbe.get(key);
      if (node.hasValue()) {
        value = node.asString().orElse(null);
      }
    }
    return value;
  }

  static String toEnvKey(String key) {
    return key.replace('.', '_').replace('-', '_').toUpperCase(Locale.ROOT);
  }

  private static Map<String, String> flatten(io.helidon.config.Config cfg) {
    try {
      return cfg.asMap().orElse(Map.of());
    } catch (io.helidon.config.ConfigException ex) {
      throw new ConfigException("Failed to inspect dynamic configuration snapshot", ex);
    }
  }

  private record SnapshotState(
      io.helidon.config.Config helidon, SnapshotConfig snapshot, Map<String, String> flatValues) {}

  record DynamicConfigState(
      io.helidon.config.Config helidonConfig,
      Supplier<io.helidon.config.Config> snapshotSupplier,
      @Nullable Function<String, String> systemPropertyLookup,
      @Nullable Function<String, String> envLookup,
      List<Runnable> hooks) {}

  private static final class SnapshotConfig implements Config {
    private final io.helidon.config.Config helidon;
    private final @Nullable Function<String, String> systemPropertyLookup;
    private final @Nullable Function<String, String> envLookup;

    private SnapshotConfig(
        io.helidon.config.Config helidon,
        @Nullable Function<String, String> systemPropertyLookup,
        @Nullable Function<String, String> envLookup) {
      this.helidon = helidon;
      this.systemPropertyLookup = systemPropertyLookup;
      this.envLookup = envLookup;
    }

    @Override
    public Optional<String> getString(String key) {
      Objects.requireNonNull(key, "key must not be null");
      Optional<String> override = lookupOverride(key);
      if (override.isPresent()) {
        return override;
      }
      try {
        io.helidon.config.Config node = helidon.get(key);
        return node.hasValue()
            ? Optional.ofNullable(node.asString().orElse(null))
            : Optional.empty();
      } catch (io.helidon.config.ConfigException ex) {
        throw new ConfigException("Failed to read string config key: " + key, ex);
      }
    }

    @Override
    public Optional<List<String>> getList(String key) {
      Objects.requireNonNull(key, "key must not be null");
      if (lookupOverride(key).isPresent()) {
        return Config.super.getList(key);
      }
      try {
        io.helidon.config.Config node = helidon.get(key);
        if (node.exists() && node.isList()) {
          return Optional.ofNullable(node.asList(String.class).orElse(null)).map(List::copyOf);
        }
        return Config.super.getList(key);
      } catch (io.helidon.config.ConfigException ex) {
        throw new ConfigException("Failed to read list config key: " + key, ex);
      }
    }

    private Optional<String> lookupOverride(String key) {
      String value = systemPropertyLookup != null ? systemPropertyLookup.apply(key) : null;
      if (value == null && envLookup != null) {
        value = envLookup.apply(toEnvKey(key));
      }
      return Optional.ofNullable(value);
    }
  }
}
