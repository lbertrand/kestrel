package io.kestrel.media.json;

import java.lang.reflect.Type;
import java.util.Objects;

import io.avaje.jsonb.Types;

/**
 * Factory helpers for constructing parameterized JSON {@link Type} descriptors without exposing
 * third-party serialization library types.
 */
public final class JsonTypes {

  private JsonTypes() {}

  /**
   * Creates a {@link Type} representing {@code java.util.List<E>}.
   *
   * @param elementType The list element type.
   * @return A {@link Type} descriptor for the list.
   */
  public static Type listOf(Type elementType) {
    return Types.listOf(Objects.requireNonNull(elementType, "elementType must not be null"));
  }

  /**
   * Creates a {@link Type} representing {@code java.util.Set<E>}.
   *
   * @param elementType The set element type.
   * @return A {@link Type} descriptor for the set.
   */
  public static Type setOf(Type elementType) {
    return Types.setOf(Objects.requireNonNull(elementType, "elementType must not be null"));
  }

  /**
   * Creates a {@link Type} representing {@code java.util.Map<String, V>}.
   *
   * @param valueType The map value type.
   * @return A {@link Type} descriptor for the map.
   */
  public static Type mapOf(Type valueType) {
    return Types.mapOf(Objects.requireNonNull(valueType, "valueType must not be null"));
  }

  /**
   * Creates a {@link Type} representing an array of {@code componentType}.
   *
   * @param componentType The array component type.
   * @return A {@link Type} descriptor for the array.
   */
  public static Type arrayOf(Type componentType) {
    return Types.arrayOf(Objects.requireNonNull(componentType, "componentType must not be null"));
  }

  /**
   * Creates a {@link Type} representing a parameterized type {@code rawType<typeArguments...>}.
   *
   * @param rawType The raw generic type.
   * @param typeArguments The type arguments.
   * @return A {@link Type} descriptor for the parameterized type.
   */
  public static Type parameterized(Type rawType, Type... typeArguments) {
    Objects.requireNonNull(rawType, "rawType must not be null");
    Objects.requireNonNull(typeArguments, "typeArguments must not be null");
    return Types.newParameterizedType(rawType, typeArguments);
  }
}
