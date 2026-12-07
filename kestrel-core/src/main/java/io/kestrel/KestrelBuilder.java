package io.kestrel;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

/**
 * Abstract builder for creating a Kestrel server instance. Implementations of this builder will
 * provide the concrete server.
 */
public abstract class KestrelBuilder {

  protected @Nullable Integer port;
  protected @Nullable String host;
  protected @Nullable Duration shutdownTimeout;
  protected @Nullable Config config;
  protected final List<RouteProvider> routeProviders = new ArrayList<>();
  protected final List<KestrelFilter> filters = new ArrayList<>();
  protected final List<LifecycleComponent> components = new ArrayList<>();
  protected final List<ServerFeature> serverFeatures = new ArrayList<>();
  protected final List<ExceptionMapper> exceptionMappers = new ArrayList<>();
  protected final Map<Class<? extends Throwable>, ExceptionHandler<? extends Throwable>>
      exceptionHandlers = new LinkedHashMap<>();

  /**
   * Adds a global filter to the server. Global filters are applied to all routes.
   *
   * @param filter The filter to add.
   * @return This builder instance for chaining.
   */
  public KestrelBuilder filter(KestrelFilter filter) {
    this.filters.add(Objects.requireNonNull(filter, "filter must not be null"));
    return this;
  }

  /**
   * Adds a path-scoped filter to the server for requests matching {@code pathPrefix}.
   *
   * @param pathPrefix The path prefix to match (for example {@code "/api"} or {@code "/api/*"}).
   * @param filter The filter to apply for matching requests.
   * @return This builder instance for chaining.
   */
  public KestrelBuilder filter(String pathPrefix, KestrelFilter filter) {
    return filter(KestrelFilter.forPathPrefix(pathPrefix, filter));
  }

  /**
   * Sets the port for the server to listen on.
   *
   * <p>This value takes precedence over any value set in configuration files.
   *
   * @param port The port number.
   * @return This builder instance for chaining.
   */
  public KestrelBuilder port(int port) {
    if (port < 0 || port > 65535) {
      throw new IllegalArgumentException("port must be between 0 and 65535, got: " + port);
    }
    this.port = port;
    return this;
  }

  /**
   * Sets the host for the server to bind to.
   *
   * <p>This value takes precedence over any value set in configuration files.
   *
   * @param host The host address.
   * @return This builder instance for chaining.
   */
  public KestrelBuilder host(String host) {
    this.host = Objects.requireNonNull(host, "host must not be null");
    return this;
  }

  /**
   * Sets the graceful shutdown timeout for server components.
   *
   * <p>This value takes precedence over any value set in configuration files.
   *
   * @param duration The shutdown timeout duration.
   * @return This builder instance for chaining.
   */
  public KestrelBuilder shutdownTimeout(Duration duration) {
    Objects.requireNonNull(duration, "duration must not be null");
    if (duration.isNegative()) {
      throw new IllegalArgumentException("shutdownTimeout must not be negative");
    }
    this.shutdownTimeout = duration;
    return this;
  }

  /**
   * Sets the {@link Config} instance used by the server and startup route configuration.
   *
   * @param config The configuration instance to use.
   * @return This builder instance for chaining.
   */
  public KestrelBuilder config(Config config) {
    this.config = Objects.requireNonNull(config, "config must not be null");
    return this;
  }

  /**
   * Adds a route provider to the server configuration. Multiple providers can be added.
   *
   * @param provider A {@link RouteProvider} that defines a set of routes.
   * @return This builder instance for chaining.
   */
  public KestrelBuilder routes(RouteProvider provider) {
    this.routeProviders.add(Objects.requireNonNull(provider, "provider must not be null"));
    return this;
  }

  /**
   * Adds a configuration-aware route provider bound with startup {@link Config}.
   *
   * @param provider A {@link ConfigRouteProvider} receiving both router and startup config.
   * @return This builder instance for chaining.
   */
  public KestrelBuilder routes(ConfigRouteProvider provider) {
    Objects.requireNonNull(provider, "provider must not be null");
    return routes(new ConfigRouteProviderAdapter(provider));
  }

  /**
   * Adds a lifecycle component to the server.
   *
   * @param component The component to add.
   * @return This builder instance for chaining.
   */
  public KestrelBuilder addComponent(LifecycleComponent component) {
    this.components.add(Objects.requireNonNull(component, "component must not be null"));
    return this;
  }

  /**
   * Adds a server feature to the server configuration.
   *
   * @param feature The feature to add.
   * @return This builder instance for chaining.
   */
  public KestrelBuilder feature(ServerFeature feature) {
    this.serverFeatures.add(Objects.requireNonNull(feature, "feature must not be null"));
    return this;
  }

  /**
   * Registers a typed handler for exceptions matching {@code exceptionType} (including subtypes).
   *
   * <p>More specific subtypes automatically take precedence over superclasses regardless of
   * registration order.
   *
   * @param exceptionType The exception class to handle.
   * @param handler The handler invoked when a matching exception is thrown.
   * @param <E> The exception type.
   * @return This builder instance for chaining.
   */
  public <E extends Throwable> KestrelBuilder exception(
      Class<E> exceptionType, ExceptionHandler<E> handler) {
    Objects.requireNonNull(exceptionType, "exceptionType must not be null");
    Objects.requireNonNull(handler, "handler must not be null");
    this.exceptionHandlers.put(exceptionType, handler);
    return this;
  }

  /**
   * Registers a general-purpose {@link ExceptionMapper} (such as an AOT-generated mapper).
   *
   * @param mapper The exception mapper to add.
   * @return This builder instance for chaining.
   */
  public KestrelBuilder exceptionMapper(ExceptionMapper mapper) {
    Objects.requireNonNull(mapper, "mapper must not be null");
    this.exceptionMappers.add(mapper);
    return this;
  }

  /**
   * Builds the Kestrel server instance.
   *
   * @return A Kestrel server instance.
   */
  public abstract Kestrel build();

  /**
   * Builds and starts the Kestrel server instance immediately.
   *
   * @return The started Kestrel server instance.
   */
  public Kestrel start() {
    var kestrelServer = build();
    kestrelServer.start();
    return kestrelServer;
  }

  private static final class ConfigRouteProviderAdapter implements RouteProvider {

    private final ConfigRouteProvider delegate;

    private ConfigRouteProviderAdapter(ConfigRouteProvider delegate) {
      this.delegate = delegate;
    }

    @Override
    public void configure(Router router) {
      delegate.configure(router, Config.load());
    }

    @Override
    public void configure(Router router, Config resolvedConfig) {
      delegate.configure(router, resolvedConfig);
    }
  }
}
