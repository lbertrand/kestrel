package io.kestrel;

import java.util.List;
import java.util.Optional;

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
   * @return The raw {@link java.io.InputStream} of the request.
   */
  java.io.InputStream inputStream();

  /**
   * Deserializes the request body into an object of the specified type. This typically expects the
   * request body to be in JSON format.
   *
   * @param type The class of the object to create.
   * @param <T> The type of the object.
   * @return An instance of the specified type.
   */
  <T> T body(Class<T> type);

  /**
   * Gets the raw request body as a String.
   *
   * @return The raw request body as a String.
   */
  String body();
}
