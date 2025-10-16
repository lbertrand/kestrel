package io.kestrel;

import java.util.List;

import io.kestrel.routing.RouterTree;

/** Defines the programmatic routing API for the Kestrel server. */
public class Router {

  /**
   * A record representing a single route definition, containing the HTTP method, path, and handler.
   *
   * @param httpMethod The HTTP method.
   * @param path The path pattern.
   * @param handler The handler, which must be a {@link RouteHandler} (e.g., a {@link
   *     RequestHandler} or {@link ConfigRequestHandler}).
   * @param filters The list of filters to apply to this route.
   */
  public record Route(
      HttpMethod httpMethod, String path, RouteHandler handler, List<KestrelFilter> filters) {}

  private final RouterTree tree = new RouterTree();

  /**
   * Adds a filter to all routes defined in this router and its sub-groups.
   *
   * @param filter The filter to add.
   * @return This router instance for chaining.
   */
  public Router filter(KestrelFilter filter) {
    this.tree.addFilter(filter);
    return this;
  }

  private void addRoute(HttpMethod httpMethod, String path, RouteHandler handler) {
    this.tree.addRoute(httpMethod, path, handler);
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
   * Groups a set of routes under a common path prefix.
   *
   * @param prefix The path prefix for the group.
   * @param provider A {@link RouteProvider} that will configure the routes for this group.
   * @return This router instance for chaining.
   */
  public Router group(String prefix, RouteProvider provider) {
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
