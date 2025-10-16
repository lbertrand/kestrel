package io.kestrel.aot.media.json;

import java.lang.reflect.Type;

import io.avaje.jsonb.JsonType;
import io.avaje.jsonb.Jsonb;

/**
 * Runtime helper for AOT-generated JSON logic.
 *
 * <p>This class holds the shared {@link Jsonb} instance used by generated code to obtain adapters
 * at static initialization time.
 */
public final class AotJsonRuntime {

  private static final Jsonb JSONB = Jsonb.builder().build();

  private AotJsonRuntime() {}

  /**
   * Obtains a {@link JsonType} adapter for the given type.
   *
   * @param type The reflection type (usually obtained via {@code new
   *     TypeReference<T>(){}.getType()}).
   * @param <T> The target type.
   * @return The pre-compiled adapter.
   */
  public static <T> JsonType<T> type(Type type) {
    return JSONB.type(type);
  }

  /**
   * Gets the shared Jsonb instance.
   *
   * @return The Jsonb instance.
   */
  public static Jsonb jsonb() {
    return JSONB;
  }
}
