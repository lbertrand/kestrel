package io.kestrel.routing;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import io.kestrel.CompositeExceptionMapper;
import io.kestrel.ExceptionHandler;
import io.kestrel.ExceptionMapper;
import io.kestrel.HttpMethod;
import io.kestrel.KestrelFilter;
import io.kestrel.RouteHandler;
import io.kestrel.Router;

/**
 * Manages the tree structure of routes, ensuring correct precedence. This class is responsible for
 * building and traversing the routing tree, where static path segments are prioritized over dynamic
 * (parameterized) segments.
 */
public class RouterTree {

  private final RouterNode root = new RouterNode();

  /**
   * Adds a filter to the root of the tree.
   *
   * @param filter The filter to add.
   */
  public void addFilter(KestrelFilter filter) {
    this.root.filters.add(filter);
  }

  /**
   * Adds a scoped typed exception handler to the root of the tree.
   *
   * @param exceptionType The exception class to handle.
   * @param handler The handler invoked when a matching exception is thrown.
   * @param <E> The exception type.
   */
  public <E extends Throwable> void addExceptionHandler(
      Class<E> exceptionType, ExceptionHandler<E> handler) {
    this.root.exceptionHandlers.put(exceptionType, handler);
  }

  /**
   * Adds a scoped custom exception mapper to the root of the tree.
   *
   * @param mapper The exception mapper to add.
   */
  public void addExceptionMapper(ExceptionMapper mapper) {
    this.root.exceptionMappers.add(mapper);
  }

  /**
   * Adds a route to the tree.
   *
   * @param httpMethod The HTTP method of the route.
   * @param path The path of the route.
   * @param handler The handler for the route.
   */
  public void addRoute(HttpMethod httpMethod, String path, RouteHandler handler) {
    String[] segments = path.split("/", -1);
    RouterNode currentNode = root;

    for (String segment : segments) {
      if (segment.isEmpty()) {
        continue;
      }

      if (segment.startsWith("{") && segment.endsWith("}")) {
        String paramName = segment.substring(1, segment.length() - 1);
        if (currentNode.dynamicChild == null) {
          currentNode.dynamicChild = new RouterNode();
          currentNode.dynamicChildName = paramName;
        } else if (!java.util.Objects.equals(currentNode.dynamicChildName, paramName)) {
          throw new IllegalStateException(
              "Cannot have multiple dynamic children with different names at the same level: "
                  + currentNode.dynamicChildName
                  + " vs "
                  + paramName);
        }
        currentNode = currentNode.dynamicChild;
      } else {
        currentNode = currentNode.staticChildren.computeIfAbsent(segment, k -> new RouterNode());
      }
    }

    currentNode.handlers.put(httpMethod, handler);
  }

  /**
   * Traverses the tree to produce a list of routes in the correct order (static routes before
   * dynamic routes).
   *
   * @return An ordered list of routes.
   */
  public List<Router.Route> getOrderedRoutes() {
    List<Router.Route> routes = new ArrayList<>();
    traverse(root, "", routes, new ArrayList<>(), List.of());
    return routes;
  }

  /**
   * Recursively traverses the tree to build the ordered list of routes.
   *
   * <p>This traversal ensures that at any given level of the tree, handlers for the current path
   * are added, then all static children are explored, and finally the dynamic child is explored.
   * This results in a list where more specific static routes have a higher precedence.
   *
   * @param node The current node to process.
   * @param currentPath The path built up to this point in the traversal.
   * @param routes The list where the final ordered {@link Router.Route} objects are collected.
   * @param parentFilters The filters inherited from parent nodes.
   * @param parentExceptionMappers The scoped exception mappers inherited from parent nodes.
   */
  private void traverse(
      RouterNode node,
      String currentPath,
      List<Router.Route> routes,
      List<KestrelFilter> parentFilters,
      List<ExceptionMapper> parentExceptionMappers) {
    List<KestrelFilter> currentFilters = new ArrayList<>(parentFilters);
    currentFilters.addAll(node.filters);

    List<ExceptionMapper> currentExceptionMappers = parentExceptionMappers;
    if (!node.exceptionMappers.isEmpty() || !node.exceptionHandlers.isEmpty()) {
      var scoped = new ArrayList<ExceptionMapper>(1 + parentExceptionMappers.size());
      scoped.add(new CompositeExceptionMapper(node.exceptionMappers, node.exceptionHandlers));
      scoped.addAll(parentExceptionMappers);
      currentExceptionMappers = List.copyOf(scoped);
    }

    // Add handlers for the current node
    for (var entry : node.handlers.entrySet()) {
      routes.add(
          new Router.Route(
              entry.getKey(),
              currentPath.isEmpty() ? "/" : currentPath,
              entry.getValue(),
              List.copyOf(currentFilters),
              currentExceptionMappers));
    }

    // Traverse static children first
    for (var entry : node.staticChildren.entrySet()) {
      traverse(
          entry.getValue(),
          currentPath + "/" + entry.getKey(),
          routes,
          currentFilters,
          currentExceptionMappers);
    }

    // Traverse dynamic child last
    if (node.dynamicChild != null) {
      traverse(
          node.dynamicChild,
          currentPath + "/{" + node.dynamicChildName + "}",
          routes,
          currentFilters,
          currentExceptionMappers);
    }
  }

  /**
   * Merges another router tree into this one at a specified prefix.
   *
   * @param prefix The path prefix where the other tree should be merged.
   * @param otherTree The other router tree to merge.
   */
  public void merge(String prefix, RouterTree otherTree) {
    String[] segments = prefix.split("/", -1);
    RouterNode mergeNode = root;

    for (String segment : segments) {
      if (segment.isEmpty()) {
        continue;
      }
      mergeNode = mergeNode.staticChildren.computeIfAbsent(segment, k -> new RouterNode());
    }

    mergeNode(mergeNode, otherTree.root);
  }

  private static void mergeNode(RouterNode target, RouterNode source) {
    target.handlers.putAll(source.handlers);
    target.filters.addAll(source.filters);
    target.exceptionMappers.addAll(source.exceptionMappers);
    target.exceptionHandlers.putAll(source.exceptionHandlers);
    for (Map.Entry<String, RouterNode> entry : source.staticChildren.entrySet()) {
      RouterNode existing = target.staticChildren.get(entry.getKey());
      if (existing == null) {
        target.staticChildren.put(entry.getKey(), entry.getValue());
      } else {
        mergeNode(existing, entry.getValue());
      }
    }
    RouterNode sourceDynamic = source.dynamicChild;
    if (sourceDynamic != null) {
      RouterNode targetDynamic = target.dynamicChild;
      if (targetDynamic == null) {
        target.dynamicChild = sourceDynamic;
        target.dynamicChildName = source.dynamicChildName;
      } else if (!java.util.Objects.equals(target.dynamicChildName, source.dynamicChildName)) {
        throw new IllegalStateException("Cannot merge trees with conflicting dynamic children.");
      } else {
        mergeNode(targetDynamic, sourceDynamic);
      }
    }
  }
}
