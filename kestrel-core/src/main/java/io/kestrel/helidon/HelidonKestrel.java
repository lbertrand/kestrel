package io.kestrel.helidon;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import io.kestrel.CompositeExceptionMapper;
import io.kestrel.Config;
import io.kestrel.Defaults;
import io.kestrel.ExceptionHandler;
import io.kestrel.ExceptionMapper;
import io.kestrel.Kestrel;
import io.kestrel.KestrelFilter;
import io.kestrel.LifecycleComponent;
import io.kestrel.RouteProvider;
import io.kestrel.Router;
import io.kestrel.ServerFeature;
import io.kestrel.logging.AccessLogFilter;
import io.kestrel.logging.KestrelLogging;

import io.helidon.webserver.WebServer;
import io.helidon.webserver.WebServerConfig;
import io.helidon.webserver.http.HttpRouting;
import org.jspecify.annotations.Nullable;

/** Helidon-specific implementation of the Kestrel server. */
public final class HelidonKestrel implements Kestrel {

  private static final System.Logger LOGGER = System.getLogger(HelidonKestrel.class.getName());

  private final AtomicReference<@Nullable WebServer> server = new AtomicReference<>();
  private final AtomicReference<@Nullable Thread> shutdownHook = new AtomicReference<>();
  private final AtomicBoolean stopped = new AtomicBoolean();
  private final List<LifecycleComponent> components;
  private final Config config;
  private final List<RouteProvider> routeProviders;
  private final List<KestrelFilter> filters;
  private final List<ServerFeature> serverFeatures;
  private final ExceptionMapper exceptionMapper;
  private final String host;
  private volatile int port;
  private final Duration shutdownTimeout;

  /**
   * Constructs a new HelidonKestrel server instance. This is intended for internal use by the
   * {@link HelidonKestrelBuilder}.
   *
   * @param port The port configured programmatically in the builder.
   * @param host The host configured programmatically in the builder.
   * @param shutdownTimeout The shutdown timeout configured programmatically in the builder.
   * @param routeProviders The list of user-defined route providers.
   * @param filters The list of global filters.
   * @param components The list of user-defined lifecycle components.
   * @param serverFeatures The list of user-defined server features.
   */
  public HelidonKestrel(
      Optional<Integer> port,
      Optional<String> host,
      Optional<Duration> shutdownTimeout,
      List<RouteProvider> routeProviders,
      List<KestrelFilter> filters,
      List<LifecycleComponent> components,
      List<ServerFeature> serverFeatures) {
    this(
        port,
        host,
        shutdownTimeout,
        routeProviders,
        filters,
        components,
        serverFeatures,
        List.of(),
        Map.of());
  }

  /**
   * Constructs a new HelidonKestrel server instance with exception mappings.
   *
   * @param port The port configured programmatically in the builder.
   * @param host The host configured programmatically in the builder.
   * @param shutdownTimeout The shutdown timeout configured programmatically in the builder.
   * @param routeProviders The list of user-defined route providers.
   * @param filters The list of global filters.
   * @param components The list of user-defined lifecycle components.
   * @param serverFeatures The list of user-defined server features.
   * @param exceptionMappers General-purpose exception mappers.
   * @param exceptionHandlers Typed exception handlers.
   */
  public HelidonKestrel(
      Optional<Integer> port,
      Optional<String> host,
      Optional<Duration> shutdownTimeout,
      List<RouteProvider> routeProviders,
      List<KestrelFilter> filters,
      List<LifecycleComponent> components,
      List<ServerFeature> serverFeatures,
      List<ExceptionMapper> exceptionMappers,
      Map<Class<? extends Throwable>, ExceptionHandler<? extends Throwable>> exceptionHandlers) {
    this(
        port,
        host,
        shutdownTimeout,
        routeProviders,
        filters,
        components,
        serverFeatures,
        exceptionMappers,
        exceptionHandlers,
        Optional.empty());
  }

  /**
   * Constructs a new HelidonKestrel server instance with exception mappings and explicit config.
   *
   * @param port The port configured programmatically in the builder.
   * @param host The host configured programmatically in the builder.
   * @param shutdownTimeout The shutdown timeout configured programmatically in the builder.
   * @param routeProviders The list of user-defined route providers.
   * @param filters The list of global filters.
   * @param components The list of user-defined lifecycle components.
   * @param serverFeatures The list of user-defined server features.
   * @param exceptionMappers General-purpose exception mappers.
   * @param exceptionHandlers Typed exception handlers.
   * @param config Optional explicit configuration overriding service discovery.
   */
  public HelidonKestrel(
      Optional<Integer> port,
      Optional<String> host,
      Optional<Duration> shutdownTimeout,
      List<RouteProvider> routeProviders,
      List<KestrelFilter> filters,
      List<LifecycleComponent> components,
      List<ServerFeature> serverFeatures,
      List<ExceptionMapper> exceptionMappers,
      Map<Class<? extends Throwable>, ExceptionHandler<? extends Throwable>> exceptionHandlers,
      Optional<Config> config) {
    this.routeProviders = List.copyOf(routeProviders);
    this.filters = List.copyOf(filters);
    this.components = List.copyOf(components);
    this.serverFeatures = List.copyOf(serverFeatures);
    this.exceptionMapper = new CompositeExceptionMapper(exceptionMappers, exceptionHandlers);
    this.config = Objects.requireNonNull(config, "config must not be null").orElseGet(Config::load);

    // Resolve host, giving priority to the builder's value, then config, then default
    this.host =
        host.orElse(this.config.getString(Defaults.SERVER_HOST_KEY).orElse(Defaults.DEFAULT_HOST));

    // Resolve port, giving priority to the builder's value, then config, then default
    this.port =
        port.orElse(this.config.getInt(Defaults.SERVER_PORT_KEY).orElse(Defaults.DEFAULT_PORT));

    // Resolve shutdown timeout, giving priority to the builder's value, then config, then default
    this.shutdownTimeout =
        shutdownTimeout.orElse(
            this.config
                .getLong(Defaults.SERVER_SHUTDOWN_TIMEOUT_KEY)
                .map(Duration::ofSeconds)
                .orElse(Duration.ofSeconds(Defaults.DEFAULT_SHUTDOWN_TIMEOUT_SECONDS)));
  }

  private void buildAndStartServer() {
    KestrelLogging.configure(this.config);

    // 1. Start lifecycle components
    components.forEach(LifecycleComponent::start);

    // 2. Create and configure the router from all providers
    final var router = new Router();
    boolean hasAccessLog = filters.stream().anyMatch(AccessLogFilter.class::isInstance);
    if (!hasAccessLog && KestrelLogging.isAccessLogEnabled(this.config)) {
      router.filter(AccessLogFilter.defaults());
    }
    filters.forEach(router::filter);
    routeProviders.forEach(provider -> provider.configure(router, this.config));

    // 3. Build Helidon routing from Kestrel's router
    var helidonRouterBuilder = HttpRouting.builder();
    buildHelidonRouting(router, helidonRouterBuilder);

    // 4. Build Helidon Server
    var serverConfigBuilder =
        WebServerConfig.builder().port(port).host(host).routing(helidonRouterBuilder);

    // 4.1 Process ServerFeatures and add them to the Helidon WebServer.Builder
    for (ServerFeature serverFeature : serverFeatures) {
      if (serverFeature instanceof HelidonServerFeature helidonServerFeature) {
        serverConfigBuilder.addFeature(helidonServerFeature.helidonFeature());
      } else {
        throw new IllegalArgumentException(
            "Unknown ServerFeature type: "
                + serverFeature.getClass().getName()
                + ". Must be an instance of HelidonServerFeature.");
      }
    }

    WebServer built = serverConfigBuilder.build();
    this.server.set(built);
    built.start();
    KestrelLogging.configure(this.config);
    this.port = built.port(); // Update port after starting
  }

  private void buildHelidonRouting(Router kestrelRouter, HttpRouting.Builder helidonRouterBuilder) {
    final var adapter = new HelidonKestrelHandlerAdapter(this.config, this.exceptionMapper);

    for (final var route : kestrelRouter.getRoutes()) {
      final var helidonHandler = adapter.adapt(route);

      // Register the handler for the correct HTTP method
      switch (route.httpMethod()) {
        case GET -> helidonRouterBuilder.get(route.path(), helidonHandler);
        case POST -> helidonRouterBuilder.post(route.path(), helidonHandler);
        case PUT -> helidonRouterBuilder.put(route.path(), helidonHandler);
        case DELETE -> helidonRouterBuilder.delete(route.path(), helidonHandler);
        case PATCH -> helidonRouterBuilder.patch(route.path(), helidonHandler);
        default ->
            throw new UnsupportedOperationException(
                "Unsupported HTTP method: " + route.httpMethod());
      }
    }
  }

  @Override
  public void start() {
    start(this.port);
  }

  @Override
  public void start(int port) {
    this.port = port;
    this.stopped.set(false);
    buildAndStartServer();
    LOGGER.log(
        System.Logger.Level.INFO,
        "Kestrel server starting on host {0} and port {1}",
        this.host,
        Integer.toString(actualPort()));

    Thread hook = new Thread(this::stop, "kestrel-shutdown");
    this.shutdownHook.set(hook);
    Runtime.getRuntime().addShutdownHook(hook);
  }

  @Override
  public void stop() {
    if (!this.stopped.compareAndSet(false, true)) {
      return;
    }
    Thread hook = this.shutdownHook.getAndSet(null);
    if (hook != null) {
      try {
        Runtime.getRuntime().removeShutdownHook(hook);
      } catch (IllegalStateException ignored) {
        // JVM shutdown is already in progress.
      }
    }
    LOGGER.log(System.Logger.Level.INFO, "Kestrel server shutting down...");
    WebServer activeServer = this.server.getAndSet(null);
    if (activeServer != null) {
      activeServer.stop();
    }

    // Define a default timeout for components
    Duration componentShutdownTimeout = this.shutdownTimeout;

    // Stop lifecycle components in reverse startup order
    for (int i = components.size() - 1; i >= 0; i--) {
      components.get(i).stop(componentShutdownTimeout);
    }
    if (this.config instanceof AutoCloseable closeableConfig) {
      try {
        closeableConfig.close();
      } catch (Exception e) {
        LOGGER.log(System.Logger.Level.ERROR, "Error closing Kestrel config", e);
      }
    }
    LOGGER.log(System.Logger.Level.INFO, "Kestrel server shut down.");
  }

  /**
   * Returns the actual port the server is listening on.
   *
   * @return The actual bound port.
   */
  @Override
  public int actualPort() {
    return this.port;
  }
}
