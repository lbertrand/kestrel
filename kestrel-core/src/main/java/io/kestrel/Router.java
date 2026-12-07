package io.kestrel;

import java.util.List;
import java.util.Objects;

import io.kestrel.media.MediaWriter;
import io.kestrel.routing.RouterTree;

/** Defines the programmatic routing API for the Kestrel server. */
public class Router {

  /**
   * A record representing a single route definition, containing the HTTP method, path, handler,
   * filters, and scoped exception mappers.
   *
   * @param httpMethod The HTTP method.
   * @param path The path pattern.
   * @param handler The handler, which must be a {@link RouteHandler} (e.g., a {@link
   *     RequestHandler} or {@link ConfigRequestHandler}).
   * @param filters The list of filters to apply to this route.
   * @param exceptionMappers The scoped exception mappers ordered innermost-first.
   */
  public record Route(
      HttpMethod httpMethod,
      String path,
      RouteHandler handler,
      List<KestrelFilter> filters,
      List<ExceptionMapper> exceptionMappers) {

    /** Validates and defensively copies route filters and exception mappers. */
    public Route {
      Objects.requireNonNull(httpMethod, "httpMethod must not be null");
      Objects.requireNonNull(path, "path must not be null");
      Objects.requireNonNull(handler, "handler must not be null");
      filters = filters == null ? List.of() : List.copyOf(filters);
      exceptionMappers = exceptionMappers == null ? List.of() : List.copyOf(exceptionMappers);
    }

    /**
     * Convenience constructor with no scoped exception mappers.
     *
     * @param httpMethod The HTTP method.
     * @param path The path pattern.
     * @param handler The handler.
     * @param filters The list of filters to apply to this route.
     */
    public Route(
        HttpMethod httpMethod, String path, RouteHandler handler, List<KestrelFilter> filters) {
      this(httpMethod, path, handler, filters, List.of());
    }
  }

  private final RouterTree tree = new RouterTree();

  /**
   * Adds a filter to all routes defined in this router and its sub-groups.
   *
   * @param filter The filter to add.
   * @return This router instance for chaining.
   */
  public Router filter(KestrelFilter filter) {
    Objects.requireNonNull(filter, "filter must not be null");
    this.tree.addFilter(filter);
    return this;
  }

  /**
   * Registers a scoped typed handler for exceptions matching {@code exceptionType} (including
   * subtypes) on all routes in this router and its sub-groups.
   *
   * @param exceptionType The exception class to handle.
   * @param handler The handler invoked when a matching exception is thrown.
   * @param <E> The exception type.
   * @return This router instance for chaining.
   */
  public <E extends Throwable> Router exception(
      Class<E> exceptionType, ExceptionHandler<E> handler) {
    Objects.requireNonNull(exceptionType, "exceptionType must not be null");
    Objects.requireNonNull(handler, "handler must not be null");
    this.tree.addExceptionHandler(exceptionType, handler);
    return this;
  }

  /**
   * Registers a scoped {@link ExceptionMapper} on all routes in this router and its sub-groups.
   *
   * @param mapper The exception mapper to add.
   * @return This router instance for chaining.
   */
  public Router exceptionMapper(ExceptionMapper mapper) {
    Objects.requireNonNull(mapper, "mapper must not be null");
    this.tree.addExceptionMapper(mapper);
    return this;
  }

  private void addRoute(HttpMethod httpMethod, String path, RouteHandler handler) {
    Objects.requireNonNull(path, "path must not be null");
    Objects.requireNonNull(handler, "handler must not be null");
    this.tree.addRoute(httpMethod, path, handler);
  }

  private <T> void addResultRoute(
      HttpMethod httpMethod,
      String path,
      int defaultStatus,
      MediaWriter<T> writer,
      ResultHandler<T> handler) {
    Objects.requireNonNull(path, "path must not be null");
    Objects.requireNonNull(writer, "writer must not be null");
    Objects.requireNonNull(handler, "handler must not be null");
    addRoute(
        httpMethod,
        path,
        (RequestHandler)
            (req, res) -> {
              T result = handler.handle(req);
              if (result == null) {
                res.notFound();
              } else {
                res.status(defaultStatus);
                res.send(result, writer);
              }
            });
  }

  /**
   * Registers a handler for an HTTP GET request.
   *
   * @param path The path pattern for the route.
   * @param handler The handler to execute for this route.
   * @return This router instance for chaining.
   */
  public Router get(String path, RequestHandler handler) {
    addRoute(HttpMethod.GET, path, handler);
    return this;
  }

  /**
   * Registers a handler for an HTTP GET request that requires configuration.
   *
   * @param path The path pattern for the route.
   * @param handler The configuration-aware handler to execute for this route.
   * @return This router instance for chaining.
   */
  public Router get(String path, ConfigRequestHandler handler) {
    addRoute(HttpMethod.GET, path, handler);
    return this;
  }

  /**
   * Registers a return-style {@link ResponseHandler} for an HTTP GET request.
   *
   * @param path The path pattern for the route.
   * @param handler The handler returning a {@link Response}.
   * @return This router instance for chaining.
   */
  public Router get(String path, ResponseHandler handler) {
    Objects.requireNonNull(handler, "handler must not be null");
    addRoute(HttpMethod.GET, path, handler);
    return this;
  }

  /**
   * Registers a return-style {@link ResultHandler} for an HTTP GET request serialized with an
   * explicit {@link MediaWriter}.
   *
   * @param path The path pattern for the route.
   * @param writer The writer used to serialize non-null results.
   * @param handler The handler returning a result value or {@code null} for 404.
   * @param <T> The result type.
   * @return This router instance for chaining.
   */
  public <T> Router get(String path, MediaWriter<T> writer, ResultHandler<T> handler) {
    addResultRoute(HttpMethod.GET, path, 200, writer, handler);
    return this;
  }

  /**
   * Registers a handler for an HTTP POST request.
   *
   * @param path The path pattern for the route.
   * @param handler The handler to execute for this route.
   * @return This router instance for chaining.
   */
  public Router post(String path, RequestHandler handler) {
    addRoute(HttpMethod.POST, path, handler);
    return this;
  }

  /**
   * Registers a handler for an HTTP POST request that requires configuration.
   *
   * @param path The path pattern for the route.
   * @param handler The configuration-aware handler to execute for this route.
   * @return This router instance for chaining.
   */
  public Router post(String path, ConfigRequestHandler handler) {
    addRoute(HttpMethod.POST, path, handler);
    return this;
  }

  /**
   * Registers a return-style {@link ResponseHandler} for an HTTP POST request.
   *
   * @param path The path pattern for the route.
   * @param handler The handler returning a {@link Response}.
   * @return This router instance for chaining.
   */
  public Router post(String path, ResponseHandler handler) {
    Objects.requireNonNull(handler, "handler must not be null");
    addRoute(HttpMethod.POST, path, handler);
    return this;
  }

  /**
   * Registers a return-style {@link ResultHandler} for an HTTP POST request serialized with an
   * explicit {@link MediaWriter} (responding with 201 Created for non-null results).
   *
   * @param path The path pattern for the route.
   * @param writer The writer used to serialize non-null results.
   * @param handler The handler returning a result value or {@code null} for 404.
   * @param <T> The result type.
   * @return This router instance for chaining.
   */
  public <T> Router post(String path, MediaWriter<T> writer, ResultHandler<T> handler) {
    addResultRoute(HttpMethod.POST, path, 201, writer, handler);
    return this;
  }

  /**
   * Registers a handler for an HTTP PUT request.
   *
   * @param path The path pattern for the route.
   * @param handler The handler to execute for this route.
   * @return This router instance for chaining.
   */
  public Router put(String path, RequestHandler handler) {
    addRoute(HttpMethod.PUT, path, handler);
    return this;
  }

  /**
   * Registers a handler for an HTTP PUT request that requires configuration.
   *
   * @param path The path pattern for the route.
   * @param handler The configuration-aware handler to execute for this route.
   * @return This router instance for chaining.
   */
  public Router put(String path, ConfigRequestHandler handler) {
    addRoute(HttpMethod.PUT, path, handler);
    return this;
  }

  /**
   * Registers a return-style {@link ResponseHandler} for an HTTP PUT request.
   *
   * @param path The path pattern for the route.
   * @param handler The handler returning a {@link Response}.
   * @return This router instance for chaining.
   */
  public Router put(String path, ResponseHandler handler) {
    Objects.requireNonNull(handler, "handler must not be null");
    addRoute(HttpMethod.PUT, path, handler);
    return this;
  }

  /**
   * Registers a return-style {@link ResultHandler} for an HTTP PUT request serialized with an
   * explicit {@link MediaWriter}.
   *
   * @param path The path pattern for the route.
   * @param writer The writer used to serialize non-null results.
   * @param handler The handler returning a result value or {@code null} for 404.
   * @param <T> The result type.
   * @return This router instance for chaining.
   */
  public <T> Router put(String path, MediaWriter<T> writer, ResultHandler<T> handler) {
    addResultRoute(HttpMethod.PUT, path, 200, writer, handler);
    return this;
  }

  /**
   * Registers a handler for an HTTP DELETE request.
   *
   * @param path The path pattern for the route.
   * @param handler The handler to execute for this route.
   * @return This router instance for chaining.
   */
  public Router delete(String path, RequestHandler handler) {
    addRoute(HttpMethod.DELETE, path, handler);
    return this;
  }

  /**
   * Registers a handler for an HTTP DELETE request that requires configuration.
   *
   * @param path The path pattern for the route.
   * @param handler The configuration-aware handler to execute for this route.
   * @return This router instance for chaining.
   */
  public Router delete(String path, ConfigRequestHandler handler) {
    addRoute(HttpMethod.DELETE, path, handler);
    return this;
  }

  /**
   * Registers a return-style {@link ResponseHandler} for an HTTP DELETE request.
   *
   * @param path The path pattern for the route.
   * @param handler The handler returning a {@link Response}.
   * @return This router instance for chaining.
   */
  public Router delete(String path, ResponseHandler handler) {
    Objects.requireNonNull(handler, "handler must not be null");
    addRoute(HttpMethod.DELETE, path, handler);
    return this;
  }

  /**
   * Registers a return-style {@link ResultHandler} for an HTTP DELETE request serialized with an
   * explicit {@link MediaWriter}.
   *
   * @param path The path pattern for the route.
   * @param writer The writer used to serialize non-null results.
   * @param handler The handler returning a result value or {@code null} for 404.
   * @param <T> The result type.
   * @return This router instance for chaining.
   */
  public <T> Router delete(String path, MediaWriter<T> writer, ResultHandler<T> handler) {
    addResultRoute(HttpMethod.DELETE, path, 200, writer, handler);
    return this;
  }

  /**
   * Registers a handler for an HTTP PATCH request.
   *
   * @param path The path pattern for the route.
   * @param handler The handler to execute for this route.
   * @return This router instance for chaining.
   */
  public Router patch(String path, RequestHandler handler) {
    addRoute(HttpMethod.PATCH, path, handler);
    return this;
  }

  /**
   * Registers a handler for an HTTP PATCH request that requires configuration.
   *
   * @param path The path pattern for the route.
   * @param handler The configuration-aware handler to execute for this route.
   * @return This router instance for chaining.
   */
  public Router patch(String path, ConfigRequestHandler handler) {
    addRoute(HttpMethod.PATCH, path, handler);
    return this;
  }

  /**
   * Registers a return-style {@link ResponseHandler} for an HTTP PATCH request.
   *
   * @param path The path pattern for the route.
   * @param handler The handler returning a {@link Response}.
   * @return This router instance for chaining.
   */
  public Router patch(String path, ResponseHandler handler) {
    Objects.requireNonNull(handler, "handler must not be null");
    addRoute(HttpMethod.PATCH, path, handler);
    return this;
  }

  /**
   * Registers a return-style {@link ResultHandler} for an HTTP PATCH request serialized with an
   * explicit {@link MediaWriter}.
   *
   * @param path The path pattern for the route.
   * @param writer The writer used to serialize non-null results.
   * @param handler The handler returning a result value or {@code null} for 404.
   * @param <T> The result type.
   * @return This router instance for chaining.
   */
  public <T> Router patch(String path, MediaWriter<T> writer, ResultHandler<T> handler) {
    addResultRoute(HttpMethod.PATCH, path, 200, writer, handler);
    return this;
  }

  /**
   * Groups a set of routes under a common path prefix.
   *
   * @param prefix The path prefix for the group.
   * @param provider A {@link RouteProvider} that will configure the routes for this group.
   * @return This router instance for chaining.
   */
  public Router group(String prefix, RouteProvider provider) {
    Objects.requireNonNull(prefix, "prefix must not be null");
    Objects.requireNonNull(provider, "provider must not be null");
    Router groupRouter = new Router();
    provider.configure(groupRouter);
    this.tree.merge(prefix, groupRouter.getTree());
    return this;
  }

  /** Gets the list of defined routes in a guaranteed order (static before dynamic). */
  public List<Route> getRoutes() {
    return tree.getOrderedRoutes();
  }

  /** Package-private method to expose the internal tree for merging. */
  RouterTree getTree() {
    return this.tree;
  }
}
