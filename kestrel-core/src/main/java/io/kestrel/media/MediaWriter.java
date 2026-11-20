package io.kestrel.media;

import java.io.OutputStream;

/**
 * Serializes an HTTP response body to an {@link OutputStream} without runtime reflection.
 *
 * @param <T> The value type handled by this writer.
 */
public interface MediaWriter<T> {

  /**
   * Returns the MIME {@code Content-Type} header value produced by this writer.
   *
   * @return The {@code Content-Type} value (for example, {@code application/json}).
   */
  String contentType();

  /**
   * Serializes the given value to the provided output stream.
   *
   * @param value The body value to serialize.
   * @param out The response body output stream.
   */
  void write(T value, OutputStream out);
}
