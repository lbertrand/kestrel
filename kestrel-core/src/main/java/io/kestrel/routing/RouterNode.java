package io.kestrel.routing;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import io.kestrel.ExceptionHandler;
import io.kestrel.ExceptionMapper;
import io.kestrel.HttpMethod;
import io.kestrel.KestrelFilter;
import io.kestrel.RouteHandler;

import org.jspecify.annotations.Nullable;

/**
 * A node in the routing tree. Represents a single path segment. This class is package-private and
 * intended for internal use by the RouterTree.
 */
class RouterNode {

  /**
   * Handlers associated with this specific node (e.g., for a request that terminates at this path
   * segment).
   */
  final Map<HttpMethod, RouteHandler> handlers = new EnumMap<>(HttpMethod.class);

  /** Filters associated with this specific node. */
  final List<KestrelFilter> filters = new ArrayList<>();

  /** Scoped custom exception mappers associated with this specific node. */
  final List<ExceptionMapper> exceptionMappers = new ArrayList<>();

  /** Scoped typed exception handlers associated with this specific node. */
  final Map<Class<? extends Throwable>, ExceptionHandler<? extends Throwable>> exceptionHandlers =
      new LinkedHashMap<>();

  /** Child nodes representing static path segments (e.g., /users, /profile). */
  final Map<String, RouterNode> staticChildren = new TreeMap<>();

  /**
   * A single child node representing a dynamic/parameterized path segment (e.g., /{id}). A node can
   * only have one dynamic child.
   */
  @Nullable RouterNode dynamicChild;

  /** The name of the dynamic child's parameter (e.g., "id" from "/{id}"). */
  @Nullable String dynamicChildName;
}
