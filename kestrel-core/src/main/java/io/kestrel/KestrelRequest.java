package io.kestrel;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import io.kestrel.exception.MediaMappingException;
import io.kestrel.http.HttpHeaderNames;
import io.kestrel.http.MultipartForm;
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
   * Gets the first value of an HTTP request header by case-insensitive name.
   *
   * @param name The header name.
   * @return An {@link Optional} containing the header value, or empty if absent.
   */
  Optional<String> header(String name);

  /**
   * Gets the first value of an HTTP request header converted to {@code type}.
   *
   * @param name The header name.
   * @param type The target scalar class (e.g., {@code String.class}, {@code Long.class}).
   * @param <T> The target type.
   * @return An {@link Optional} containing the converted header value, or empty if absent or
   *     unparseable.
   */
  <T> Optional<T> header(String name, Class<T> type);

  /**
   * Gets all values for the given HTTP request header name.
   *
   * @param name The header name.
   * @return An immutable list of header values (empty if absent).
   */
  List<String> headers(String name);

  /**
   * Gets an immutable view of all HTTP request headers.
   *
   * @return A map of header names to immutable lists of values.
   */
  Map<String, List<String>> headers();

  /**
   * Gets the first value of an HTTP cookie by name.
   *
   * @param name The cookie name.
   * @return An {@link Optional} containing the cookie value, or empty if absent.
   */
  Optional<String> cookie(String name);

  /**
   * Gets the first value of an HTTP cookie converted to {@code type}.
   *
   * @param name The cookie name.
   * @param type The target scalar class.
   * @param <T> The target type.
   * @return An {@link Optional} containing the converted cookie value, or empty if absent or
   *     unparseable.
   */
  <T> Optional<T> cookie(String name, Class<T> type);

  /**
   * Gets an immutable view of all HTTP request cookies.
   *
   * @return A map of cookie names to immutable lists of values.
   */
  Map<String, List<String>> cookies();

  /**
   * Returns the HTTP method name (for example {@code "GET"} or {@code "POST"}).
   *
   * @return The HTTP method name.
   */
  String method();

  /**
   * Returns the decoded request path (for example {@code "/api/items/42"}).
   *
   * @return The decoded request path.
   */
  String path();

  /**
   * Returns the full requested URI string.
   *
   * @return The full request URI.
   */
  String uri();

  /**
   * Returns the remote client host/IP address if available from the transport layer.
   *
   * @return An {@link Optional} containing the remote client address, or empty if unavailable.
   */
  default Optional<String> remoteAddress() {
    return Optional.empty();
  }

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

  /**
   * Parses a {@code multipart/form-data} request body with strict byte and part count bounds.
   *
   * @param maxTotalBytes Maximum total request body bytes permitted ({@code >= 1}).
   * @param maxParts Maximum number of parts permitted ({@code >= 1}).
   * @return Parsed {@link MultipartForm}.
   */
  default MultipartForm multipart(long maxTotalBytes, int maxParts) {
    try (InputStream in = inputStream()) {
      return MultipartForm.parse(
          header(HttpHeaderNames.CONTENT_TYPE).orElse(null), in, maxTotalBytes, maxParts);
    } catch (IOException e) {
      throw new MediaMappingException("Failed to read multipart request stream", e);
    }
  }
}
