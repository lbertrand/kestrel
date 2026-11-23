package io.kestrel;

import java.io.InputStream;
import java.util.List;
import java.util.Optional;

import io.kestrel.media.MediaReader;

/**
 * Represents an incoming Kestrel HTTP request.
 *
 * <p>This will act as a thin wrapper around the underlying Helidon request.
 */
public interface KestrelRequest {

  /**
   * Gets a path parameter by name.
   *
   * @param name The name of the path parameter (e.g., "id" from "/users/{id}").
   * @return An {@link Optional} containing the parameter value, or an empty Optional if not found.
   */
  Optional<String> pathParam(String name);

  /**
   * Gets a path parameter by name and converts it to the specified type.
   *
   * @param name The name of the path parameter.
   * @param type The class of the object to create.
   * @param <T> The type of the object.
   * @return An {@link Optional} containing the parameter value, or an empty Optional if not found
   *     or cannot be converted.
   */
  <T> Optional<T> pathParam(String name, Class<T> type);

  /**
   * Gets the first query parameter value for the given name.
   *
   * @param name The name of the query parameter.
   * @return An {@link Optional} containing the parameter value, or an empty Optional if not found.
   */
  Optional<String> queryParam(String name);

  /**
   * Gets the first query parameter value for the given name and converts it to the specified type.
   *
   * @param name The name of the query parameter.
   * @param type The class of the object to create.
   * @param <T> The type of the object.
   * @return An {@link Optional} containing the parameter value, or an empty Optional if not found
   *     or cannot be converted.
   */
  <T> Optional<T> queryParam(String name, Class<T> type);

  /**
   * Gets all query parameter values for the given name.
   *
   * @param name The name of the query parameter.
   * @return A List of all parameter values for the given name, or an empty list if none are found.
   */
  List<String> queryParams(String name);

  /**
   * Gets the raw input stream of the request body.
   *
   * <p>This provides a direct "escape hatch" for advanced use cases where framework-managed
   * buffering or parsing is not desired.
   *
   * @return The raw {@link InputStream} of the request.
   */
  InputStream inputStream();

  /**
   * Deserializes the request body using an explicit zero-reflection {@link MediaReader}.
   *
   * @param reader The reader used to deserialize the request body stream.
   * @param <T> The target type.
   * @return The deserialized instance.
   */
  <T> T body(MediaReader<T> reader);

  /**
   * Gets the raw request body as a String.
   *
   * @return The raw request body as a String.
   */
  String body();

  /**
   * Returns the active trace identifier bound to the current request scope, or {@code "none"} if
   * unbound.
   *
   * @return The active trace ID.
   */
  default String traceId() {
    return TraceContext.currentTraceId();
  }

  /**
   * Returns the active {@link TraceContext} bound to the current request scope, if any.
   *
   * @return An {@link Optional} containing the current {@link TraceContext}.
   */
  default Optional<TraceContext> traceContext() {
    return TraceContext.current();
  }
}
