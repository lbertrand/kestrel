package io.kestrel.media;

import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Type;

import io.kestrel.http.KestrelHeaders;

/**
 * SPI for pluggable media support (JSON, XML, etc.). Implementations adapt underlying engines
 * (Avaje, Jackson, etc.) to Kestrel.
 */
public interface MediaSupport {

  /**
   * Unique name of this support (e.g., "json-avaje", "json-yasson").
   *
   * @return The unique name.
   */
  String name();

  /**
   * Reads the request body into the specified type.
   *
   * @param in The input stream to read from.
   * @param type The type to read.
   * @param headers The request headers.
   * @param <T> The target type.
   * @return The deserialized object.
   */
  <T> T read(InputStream in, Type type, KestrelHeaders headers);

  /**
   * Writes the response body.
   *
   * @param out The output stream to write to.
   * @param body The body object to write.
   * @param type The type of the body object.
   * @param headers The response headers (and potentially request headers if available).
   */
  void write(OutputStream out, Object body, Type type, KestrelHeaders headers);

  /**
   * Checks if this support handles the given context.
   *
   * @param headers The headers (Content-Type for read, Accept for write).
   * @param type The target type.
   * @return True if supported.
   */
  boolean supports(KestrelHeaders headers, Type type);
}
