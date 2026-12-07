package io.kestrel.media.json;

import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Type;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import io.kestrel.MimeTypes;
import io.kestrel.exception.MediaMappingException;
import io.kestrel.exception.PayloadTooLargeException;
import io.kestrel.media.MediaCodec;

import io.avaje.jsonb.JsonType;
import io.avaje.jsonb.Jsonb;

/**
 * Zero-reflection {@link MediaCodec} for JSON backed by compile-time generated adapters.
 *
 * @param <T> The value type serialized and deserialized by this codec.
 */
public final class JsonCodec<T> implements MediaCodec<T> {

  /** Default maximum JSON request payload size in bytes (10 MiB). */
  public static final int DEFAULT_MAX_PAYLOAD_BYTES = 10 * 1024 * 1024;

  /** Default maximum JSON object/array nesting depth. */
  public static final int DEFAULT_MAX_NESTING_DEPTH = 128;

  private static final Jsonb JSONB = Jsonb.builder().build();
  private static final ClassValue<JsonCodec<?>> CLASS_CODEC_CACHE =
      new ClassValue<>() {
        @Override
        protected JsonCodec<?> computeValue(Class<?> type) {
          return new JsonCodec<>(
              JSONB.type(type), DEFAULT_MAX_PAYLOAD_BYTES, DEFAULT_MAX_NESTING_DEPTH);
        }
      };
  private static final Map<Type, JsonCodec<?>> TYPE_CODEC_CACHE = new ConcurrentHashMap<>();

  private final JsonType<T> jsonType;
  private final int maxPayloadBytes;
  private final int maxNestingDepth;

  private JsonCodec(JsonType<T> jsonType, int maxPayloadBytes, int maxNestingDepth) {
    this.jsonType = jsonType;
    this.maxPayloadBytes = maxPayloadBytes;
    this.maxNestingDepth = maxNestingDepth;
  }

  /**
   * Creates or returns a cached {@link JsonCodec} for the given class.
   *
   * @param type The target class.
   * @param <T> The target type.
   * @return A zero-reflection JSON codec for {@code type}.
   */
  @SuppressWarnings("unchecked")
  public static <T> JsonCodec<T> of(Class<T> type) {
    Objects.requireNonNull(type, "type must not be null");
    return (JsonCodec<T>) CLASS_CODEC_CACHE.get(type);
  }

  /**
   * Creates a {@link JsonCodec} for the given {@link Type} descriptor (for example, built via
   * {@link JsonTypes}).
   *
   * @param type The target type descriptor.
   * @param <T> The target type.
   * @return A zero-reflection JSON codec for {@code type}.
   */
  @SuppressWarnings("unchecked")
  public static <T> JsonCodec<T> of(Type type) {
    Objects.requireNonNull(type, "type must not be null");
    if (type instanceof Class<?> clazz) {
      return (JsonCodec<T>) of(clazz);
    }
    return (JsonCodec<T>)
        TYPE_CODEC_CACHE.computeIfAbsent(
            type,
            key ->
                new JsonCodec<>(
                    JSONB.type(key), DEFAULT_MAX_PAYLOAD_BYTES, DEFAULT_MAX_NESTING_DEPTH));
  }

  /**
   * Returns a copy of this codec enforcing custom payload size and JSON nesting depth limits.
   *
   * @param maxPayloadBytes Maximum input stream size in bytes (must be {@code > 0}).
   * @param maxNestingDepth Maximum object/array nesting depth (must be {@code > 0}).
   * @return A configured {@link JsonCodec}.
   */
  public JsonCodec<T> withLimits(int maxPayloadBytes, int maxNestingDepth) {
    if (maxPayloadBytes <= 0) {
      throw new IllegalArgumentException("maxPayloadBytes must be > 0");
    }
    if (maxNestingDepth <= 0) {
      throw new IllegalArgumentException("maxNestingDepth must be > 0");
    }
    return new JsonCodec<>(this.jsonType, maxPayloadBytes, maxNestingDepth);
  }

  /**
   * Creates a {@link JsonCodec} for {@code List<E>}.
   *
   * @param elementType The list element class.
   * @param <E> The element type.
   * @return A zero-reflection JSON codec for {@code List<E>}.
   */
  public static <E> JsonCodec<List<E>> listOf(Class<E> elementType) {
    return of(JsonTypes.listOf(elementType));
  }

  /**
   * Creates a {@link JsonCodec} for {@code List<E>} from a generic element {@link Type}.
   *
   * @param elementType The list element type descriptor.
   * @param <E> The element type.
   * @return A zero-reflection JSON codec for {@code List<E>}.
   */
  public static <E> JsonCodec<List<E>> listOf(Type elementType) {
    return of(JsonTypes.listOf(elementType));
  }

  /**
   * Creates a {@link JsonCodec} for {@code Set<E>}.
   *
   * @param elementType The set element class.
   * @param <E> The element type.
   * @return A zero-reflection JSON codec for {@code Set<E>}.
   */
  public static <E> JsonCodec<Set<E>> setOf(Class<E> elementType) {
    return of(JsonTypes.setOf(elementType));
  }

  /**
   * Creates a {@link JsonCodec} for {@code Set<E>} from a generic element {@link Type}.
   *
   * @param elementType The set element type descriptor.
   * @param <E> The element type.
   * @return A zero-reflection JSON codec for {@code Set<E>}.
   */
  public static <E> JsonCodec<Set<E>> setOf(Type elementType) {
    return of(JsonTypes.setOf(elementType));
  }

  /**
   * Creates a {@link JsonCodec} for {@code Map<String, V>}.
   *
   * @param valueType The map value class.
   * @param <V> The map value type.
   * @return A zero-reflection JSON codec for {@code Map<String, V>}.
   */
  public static <V> JsonCodec<Map<String, V>> mapOf(Class<V> valueType) {
    return of(JsonTypes.mapOf(valueType));
  }

  /**
   * Creates a {@link JsonCodec} for {@code Map<String, V>} from a generic value {@link Type}.
   *
   * @param valueType The map value type descriptor.
   * @param <V> The map value type.
   * @return A zero-reflection JSON codec for {@code Map<String, V>}.
   */
  public static <V> JsonCodec<Map<String, V>> mapOf(Type valueType) {
    return of(JsonTypes.mapOf(valueType));
  }

  @Override
  public String contentType() {
    return MimeTypes.APPLICATION_JSON;
  }

  @Override
  public T read(InputStream in) {
    Objects.requireNonNull(in, "in must not be null");
    try {
      return jsonType.fromJson(new GuardedJsonInputStream(in, maxPayloadBytes, maxNestingDepth));
    } catch (PayloadTooLargeException | MediaMappingException e) {
      throw e;
    } catch (RuntimeException e) {
      throw new MediaMappingException("Failed to deserialize JSON", e);
    }
  }

  @Override
  public void write(T value, OutputStream out) {
    Objects.requireNonNull(out, "out must not be null");
    try {
      jsonType.toJson(value, out);
    } catch (RuntimeException e) {
      throw MediaMappingException.serverWrite("Failed to serialize JSON", e);
    }
  }
}
