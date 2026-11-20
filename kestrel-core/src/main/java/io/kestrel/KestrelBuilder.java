package io.kestrel;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Abstract builder for creating a Kestrel server instance. Implementations of this builder will
 * provide the concrete server.
 */
public abstract class KestrelBuilder {

  protected Optional<Integer> port = Optional.empty();
  protected Optional<String> host = Optional.empty();
  protected Optional<Duration> shutdownTimeout = Optional.empty();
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
    this.filters.add(filter);
    return this;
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
    this.port = Optional.of(port);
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
    this.host = Optional.of(host);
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
    this.shutdownTimeout = Optional.of(duration);
    return this;
  }

  /**
   * Adds a route provider to the server configuration. Multiple providers can be added.
   *
   * @param provider A {@link RouteProvider} that defines a set of routes.
   * @return This builder instance for chaining.
   */
  public KestrelBuilder routes(RouteProvider provider) {
    this.routeProviders.add(provider);
    return this;
  }

  /**
   * Adds a lifecycle component to the server.
   *
   * @param component The component to add.
   * @return This builder instance for chaining.
   */
  public KestrelBuilder addComponent(LifecycleComponent component) {
    this.components.add(component);
    return this;
  }

  /**
   * Adds a server feature to the server configuration.
   *
   * @param feature The feature to add.
   * @return This builder instance for chaining.
   */
  public KestrelBuilder feature(ServerFeature feature) {
    this.serverFeatures.add(feature);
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
}
