package io.kestrel.testing;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;

/**
 * References a generic type.
 *
 * <p>This class is used to capture generic type information at runtime for testing assertions.
 *
 * <p>To usage, create an anonymous subclass:
 *
 * <pre>{@code
 * TypeReference<List<String>> ref = new TypeReference<List<String>>() {};
 * }</pre>
 *
 * @param <T> The type to capture.
 */
public abstract class TypeReference<T> {

  private final Type type;

  protected TypeReference() {
    Type superClass = getClass().getGenericSuperclass();
    if (superClass instanceof Class) {
      throw new IllegalArgumentException("TypeReference requires a generic type parameter.");
    }
    this.type = ((ParameterizedType) superClass).getActualTypeArguments()[0];
  }

  public Type getType() {
    return type;
  }
}
