package io.kestrel;

/**
 * Represents an outgoing Kestrel HTTP response.
 *
 * <p>This will act as a thin wrapper around the underlying Helidon response.
 */
public interface KestrelResponse {

  /**
   * Sets the HTTP status code for the response.
   *
   * @param code The status code.
   * @return This response instance for chaining.
   */
  KestrelResponse status(int code);

  /**
   * Adds a header to the response.
   *
   * @param name The name of the header.
   * @param value The value of the header.
   * @return This response instance for chaining.
   */
  KestrelResponse header(String name, String value);

  /**
   * Gets the raw output stream for the response.
   *
   * <p>This provides a direct "escape hatch" for advanced use cases (like streaming large files or
   * AOT-optimized serialization) where framework-managed buffering is not desired.
   *
   * @return The raw {@link java.io.OutputStream} for the response.
   */
  java.io.OutputStream outputStream();

  /**
   * Sends a string as the response body with a `Content-Type` of `text/plain`. If the status has
   * not been set, it will default to 200 (OK).
   *
   * @param body The string to send.
   */
  void send(String body);

  /**
   * Serializes a body object using the configured media support and sends it as the response body.
   * If the status has not been set, it will default to 200 (OK).
   *
   * @param body The body to serialize and send.
   */
  void send(Object body);

  /** Sends an empty response with a 200 (OK) status. */
  void ok();

  /**
   * Sends a string response body with a 200 (OK) status.
   *
   * @param body The string body to send.
   */
  void ok(String body);

  /**
   * Serializes a body object using the configured media support and sends it with a 200 (OK)
   * status.
   *
   * @param body The body to serialize.
   */
  void ok(Object body);

  /**
   * Sends an empty response with a 201 (Created) status and a Location header.
   *
   * @param location The value of the Location header.
   */
  void created(String location);

  /**
   * Serializes a body object using the configured media support and sends it with a 201 (Created)
   * status.
   *
   * @param body The body to serialize.
   */
  void created(Object body);

  /**
   * Serializes a body object using the configured media support and sends it with a 201 (Created)
   * status and a Location header.
   *
   * @param body The body to serialize.
   * @param location The value of the Location header.
   */
  void created(Object body, String location);

  /** Sends an empty response with a 204 (No Content) status. */
  void noContent();

  /** Sends an empty response with a 404 (Not Found) status. */
  void notFound();

  /**
   * Sends a string response body with a 404 (Not Found) status.
   *
   * @param body The string body to send.
   */
  void notFound(String body);

  /**
   * Serializes a body object using the configured media support and sends it with a 404 (Not Found)
   * status.
   *
   * @param body The body to serialize.
   */
  void notFound(Object body);

  /**
   * Sends a string response body with a 400 (Bad Request) status.
   *
   * @param body The string body to send.
   */
  void badRequest(String body);

  /**
   * Serializes a body object using the configured media support and sends it with a 400 (Bad
   * Request) status.
   *
   * @param body The body to serialize.
   */
  void badRequest(Object body);
}
