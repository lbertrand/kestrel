package io.kestrel.media;

import java.io.InputStream;

/**
 * Deserializes an HTTP request body from an {@link InputStream} without runtime reflection.
 *
 * @param <T> The target type produced by this reader.
 */
@FunctionalInterface
public interface MediaReader<T> {

  /**
   * Reads and deserializes a value of type {@code T} from the given input stream.
   *
   * @param in The request body input stream.
   * @return The deserialized value.
   */
  T read(InputStream in);
}
