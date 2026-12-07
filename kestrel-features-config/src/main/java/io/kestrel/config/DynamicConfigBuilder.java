package io.kestrel.config;

import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.Function;
import java.util.function.Supplier;

import io.kestrel.exception.ConfigException;

import io.helidon.common.media.type.MediaType;
import io.helidon.config.ConfigParsers;
import io.helidon.config.ConfigSources;
import io.helidon.config.DirectoryConfigSource;
import io.helidon.config.FileConfigSource;
import io.helidon.config.FileSystemWatcher;
import io.helidon.config.PollingStrategies;
import io.helidon.config.UrlConfigSource;
import io.helidon.config.spi.ConfigContext;
import io.helidon.config.spi.ConfigParser;
import io.helidon.config.spi.ConfigSource;
import io.helidon.config.spi.ParsableSource;
import io.helidon.config.spi.PollableSource;
import io.helidon.config.spi.PollingStrategy;
import io.helidon.config.yaml.YamlConfigParser;
import org.jspecify.annotations.Nullable;

/**
 * Fluent, library-agnostic builder for constructing {@link DynamicConfig} instances.
 *
 * <p>Sources are evaluated in the order added (earlier sources override later ones), beneath JVM
 * system properties and environment variables unless explicitly disabled.
 */
public final class DynamicConfigBuilder {

  @FunctionalInterface
  private interface SourceFactory {
    Supplier<? extends ConfigSource> create(
        @Nullable ScheduledExecutorService scheduler,
        @Nullable FileSystemWatcher watcher,
        List<Runnable> hooks);
  }

  private final List<SourceFactory> sourceFactories = new ArrayList<>();
  private @Nullable Function<String, String> systemPropertyLookup = System::getProperty;
  private @Nullable Function<String, String> envLookup = System::getenv;
  private @Nullable Duration pollInterval;
  private boolean watchFiles;

  DynamicConfigBuilder() {}

  /**
   * Adds a required filesystem configuration file (YAML or {@code .properties}).
   *
   * @param path Path to the configuration file.
   * @return This builder.
   */
  public DynamicConfigBuilder file(Path path) {
    Objects.requireNonNull(path, "path must not be null");
    return addFileSource(path, false);
  }

  /**
   * Adds an optional filesystem configuration file (YAML or {@code .properties}).
   *
   * @param path Path to the configuration file.
   * @return This builder.
   */
  public DynamicConfigBuilder optionalFile(Path path) {
    Objects.requireNonNull(path, "path must not be null");
    return addFileSource(path, true);
  }

  /**
   * Adds a required directory configuration source (each file becomes a key, ideal for mounted
   * Kubernetes ConfigMaps and Secrets).
   *
   * @param path Directory path.
   * @return This builder.
   */
  public DynamicConfigBuilder directory(Path path) {
    Objects.requireNonNull(path, "path must not be null");
    return addDirectorySource(path, false);
  }

  /**
   * Adds an optional directory configuration source.
   *
   * @param path Directory path.
   * @return This builder.
   */
  public DynamicConfigBuilder optionalDirectory(Path path) {
    Objects.requireNonNull(path, "path must not be null");
    return addDirectorySource(path, true);
  }

  /**
   * Adds a required classpath configuration resource (YAML or {@code .properties}).
   *
   * @param resource Classpath resource name.
   * @return This builder.
   */
  public DynamicConfigBuilder classpath(String resource) {
    Objects.requireNonNull(resource, "resource must not be null");
    sourceFactories.add((scheduler, watcher, hooks) -> ConfigSources.classpath(resource));
    return this;
  }

  /**
   * Adds an optional classpath configuration resource (YAML or {@code .properties}).
   *
   * @param resource Classpath resource name.
   * @return This builder.
   */
  public DynamicConfigBuilder optionalClasspath(String resource) {
    Objects.requireNonNull(resource, "resource must not be null");
    sourceFactories.add(
        (scheduler, watcher, hooks) -> ConfigSources.classpath(resource).optional());
    return this;
  }

  /**
   * Adds an in-memory key/value map source.
   *
   * @param values Configuration entries.
   * @return This builder.
   */
  public DynamicConfigBuilder map(Map<String, String> values) {
    Objects.requireNonNull(values, "values must not be null");
    Map<String, String> copy = Map.copyOf(values);
    sourceFactories.add((scheduler, watcher, hooks) -> ConfigSources.create(copy));
    return this;
  }

  /**
   * Adds a URL/URI configuration source (for example {@code file:///...} or {@code http://...}).
   *
   * @param uri Configuration URI.
   * @return This builder.
   */
  public DynamicConfigBuilder url(URI uri) {
    return addUrlSource(uri, false);
  }

  /**
   * Adds an optional URL/URI configuration source (for example {@code file:///...} or {@code
   * http://...}).
   *
   * @param uri Configuration URI.
   * @return This builder.
   */
  public DynamicConfigBuilder optionalUrl(URI uri) {
    return addUrlSource(uri, true);
  }

  private DynamicConfigBuilder addUrlSource(URI uri, boolean optional) {
    Objects.requireNonNull(uri, "uri must not be null");
    URL resolvedUrl;
    try {
      resolvedUrl = uri.toURL();
    } catch (MalformedURLException | IllegalArgumentException e) {
      throw new ConfigException("Invalid configuration URI: " + uri, e);
    }
    sourceFactories.add(
        (scheduler, watcher, hooks) -> {
          UrlConfigSource.Builder builder = ConfigSources.url(resolvedUrl).optional(optional);
          if (scheduler != null && pollInterval != null) {
            PollingStrategy strategy = createPollingStrategy(scheduler, hooks);
            builder.pollingStrategy(strategy);
          }
          if (!optional) {
            return builder;
          }
          return () -> new OptionalUrlConfigSource(builder.build());
        });
    return this;
  }

  /**
   * Enables periodic polling of reloadable sources (files, directories, URLs) at the given
   * interval.
   *
   * @param interval Strictly positive poll interval.
   * @return This builder.
   */
  public DynamicConfigBuilder pollEvery(Duration interval) {
    Objects.requireNonNull(interval, "interval must not be null");
    if (interval.isZero() || interval.isNegative()) {
      throw new IllegalArgumentException("poll interval must be positive: " + interval);
    }
    this.pollInterval = interval;
    return this;
  }

  /**
   * Enables OS filesystem change watching for file and directory configuration sources.
   *
   * @return This builder.
   */
  public DynamicConfigBuilder watchFiles() {
    this.watchFiles = true;
    return this;
  }

  /**
   * Disables JVM system property lookup overrides.
   *
   * @return This builder.
   */
  public DynamicConfigBuilder disableSystemProperties() {
    this.systemPropertyLookup = null;
    return this;
  }

  /**
   * Disables process environment variable lookup overrides.
   *
   * @return This builder.
   */
  public DynamicConfigBuilder disableEnvironmentVariables() {
    this.envLookup = null;
    return this;
  }

  /**
   * Builds the configured {@link DynamicConfig} instance.
   *
   * @return A ready-to-use {@link DynamicConfig}.
   */
  public DynamicConfig build() {
    return new DynamicConfig(buildState());
  }

  DynamicConfigBuilder systemPropertyLookup(Function<String, String> systemPropertyLookup) {
    this.systemPropertyLookup = systemPropertyLookup;
    return this;
  }

  DynamicConfigBuilder envLookup(Function<String, String> envLookup) {
    this.envLookup = envLookup;
    return this;
  }

  DynamicConfig.DynamicConfigState buildState() {
    List<Runnable> hooks = new ArrayList<>();
    ScheduledExecutorService scheduler = createSchedulerIfNeeded(hooks);
    io.helidon.config.Config helidonConfig;
    try {
      helidonConfig = buildHelidonConfig(scheduler, hooks);
    } catch (Throwable failure) {
      runHooksReverse(hooks, failure);
      throw failure;
    }
    Supplier<io.helidon.config.Config> snapshotSupplier = () -> buildHelidonConfig(null, List.of());
    return new DynamicConfig.DynamicConfigState(
        helidonConfig, snapshotSupplier, systemPropertyLookup, envLookup, hooks);
  }

  private static void runHooksReverse(List<Runnable> hooks, Throwable primaryFailure) {
    for (int i = hooks.size() - 1; i >= 0; i--) {
      try {
        hooks.get(i).run();
      } catch (RuntimeException hookFailure) {
        primaryFailure.addSuppressed(hookFailure);
      }
    }
  }

  private io.helidon.config.Config buildHelidonConfig(
      @Nullable ScheduledExecutorService scheduler, List<Runnable> hooks) {
    FileSystemWatcher sharedWatcher =
        (scheduler != null && pollInterval == null && watchFiles)
            ? createFileWatcher(scheduler, hooks)
            : null;
    List<Supplier<? extends ConfigSource>> helidonSources = new ArrayList<>(sourceFactories.size());
    for (SourceFactory factory : sourceFactories) {
      helidonSources.add(factory.create(scheduler, sharedWatcher, hooks));
    }

    io.helidon.config.Config.Builder helidonBuilder =
        io.helidon.config.Config.builder()
            .disableSystemPropertiesSource()
            .disableEnvironmentVariablesSource()
            .disableParserServices()
            .addParser(ConfigParsers.properties())
            .addParser(YamlConfigParser.create());
    if (!helidonSources.isEmpty()) {
      helidonBuilder.sources(helidonSources);
    }
    try {
      return helidonBuilder.build();
    } catch (io.helidon.config.ConfigException ex) {
      throw new ConfigException("Failed to build dynamic configuration", ex);
    }
  }

  private DynamicConfigBuilder addFileSource(Path path, boolean optional) {
    sourceFactories.add(
        (scheduler, watcher, hooks) -> {
          FileConfigSource.Builder builder = ConfigSources.file(path).optional(optional);
          attachWatchOrPoll(builder, scheduler, watcher, hooks);
          return builder;
        });
    return this;
  }

  private DynamicConfigBuilder addDirectorySource(Path path, boolean optional) {
    sourceFactories.add(
        (scheduler, watcher, hooks) -> {
          DirectoryConfigSource.Builder builder =
              ConfigSources.directory(path.toString()).optional(optional);
          attachWatchOrPoll(builder, scheduler, watcher, hooks);
          return builder;
        });
    return this;
  }

  private void attachWatchOrPoll(
      FileConfigSource.Builder builder,
      @Nullable ScheduledExecutorService scheduler,
      @Nullable FileSystemWatcher watcher,
      List<Runnable> hooks) {
    if (scheduler == null) {
      return;
    }
    if (pollInterval != null) {
      builder.pollingStrategy(createPollingStrategy(scheduler, hooks));
    } else if (watcher != null) {
      builder.changeWatcher(watcher);
    }
  }

  private void attachWatchOrPoll(
      DirectoryConfigSource.Builder builder,
      @Nullable ScheduledExecutorService scheduler,
      @Nullable FileSystemWatcher watcher,
      List<Runnable> hooks) {
    if (scheduler == null) {
      return;
    }
    if (pollInterval != null) {
      builder.pollingStrategy(createPollingStrategy(scheduler, hooks));
    } else if (watcher != null) {
      builder.changeWatcher(watcher);
    }
  }

  private @Nullable ScheduledExecutorService createSchedulerIfNeeded(List<Runnable> hooks) {
    if (pollInterval == null && !watchFiles) {
      return null;
    }
    ScheduledExecutorService scheduler =
        Executors.newSingleThreadScheduledExecutor(
            runnable -> {
              Thread thread = new Thread(runnable, "kestrel-config-watcher");
              thread.setDaemon(true);
              return thread;
            });
    hooks.add(scheduler::shutdownNow);
    return scheduler;
  }

  private PollingStrategy createPollingStrategy(
      ScheduledExecutorService scheduler, List<Runnable> hooks) {
    PollingStrategy strategy = PollingStrategies.regular(pollInterval).executor(scheduler).build();
    hooks.add(strategy::stop);
    return strategy;
  }

  private FileSystemWatcher createFileWatcher(
      ScheduledExecutorService scheduler, List<Runnable> hooks) {
    FileSystemWatcher watcher = FileSystemWatcher.builder().executor(scheduler).build();
    hooks.add(watcher::stop);
    return watcher;
  }

  static final class OptionalUrlConfigSource
      implements ConfigSource, ParsableSource, PollableSource<Instant> {

    private final UrlConfigSource delegate;

    OptionalUrlConfigSource(UrlConfigSource delegate) {
      this.delegate = delegate;
    }

    @Override
    public boolean optional() {
      return true;
    }

    @Override
    public String description() {
      return delegate.description();
    }

    @Override
    public void init(ConfigContext context) {
      delegate.init(context);
    }

    @Override
    public Optional<ConfigParser.Content> load() {
      try {
        return delegate.load();
      } catch (io.helidon.config.ConfigException e) {
        return Optional.empty();
      }
    }

    @Override
    public Optional<ConfigParser> parser() {
      return delegate.parser();
    }

    @Override
    public Optional<MediaType> mediaType() {
      return delegate.mediaType();
    }

    @Override
    public boolean isModified(Instant stamp) {
      return delegate.isModified(stamp);
    }

    @Override
    public Optional<PollingStrategy> pollingStrategy() {
      return delegate.pollingStrategy();
    }
  }
}
