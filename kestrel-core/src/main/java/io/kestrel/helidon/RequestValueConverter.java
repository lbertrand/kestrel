package io.kestrel.helidon;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/** Zero-reflection scalar value converter for HTTP request parameters, headers, and cookies. */
final class RequestValueConverter {

  private static final Map<Class<?>, Function<String, Object>> NUMERIC_PARSERS =
      Map.of(
          Integer.class, Integer::valueOf,
          int.class, Integer::valueOf,
          Long.class, Long::valueOf,
          long.class, Long::valueOf,
          Double.class, Double::valueOf,
          double.class, Double::valueOf,
          Float.class, Float::valueOf,
          float.class, Float::valueOf,
          Short.class, Short::valueOf,
          short.class, Short::valueOf);

  private RequestValueConverter() {}

  static <T> Optional<T> convert(String raw, Class<T> type) {
    Objects.requireNonNull(raw, "raw must not be null");
    Objects.requireNonNull(type, "type must not be null");
    if (type == String.class) {
      return Optional.of(cast(raw, type));
    }
    if (type == Boolean.class || type == boolean.class) {
      return parseBoolean(raw).map(v -> cast(v, type));
    }
    if (type == UUID.class) {
      return parseUuid(raw).map(v -> cast(v, type));
    }
    Function<String, Object> parser = NUMERIC_PARSERS.get(type);
    if (parser != null) {
      return parseNumeric(raw, parser).map(v -> cast(v, type));
    }
    throw new IllegalArgumentException("Unsupported request parameter type: " + type.getName());
  }

  private static Optional<Object> parseNumeric(String raw, Function<String, Object> parser) {
    try {
      return Optional.of(parser.apply(raw));
    } catch (NumberFormatException ignored) {
      return Optional.empty();
    }
  }

  private static Optional<Boolean> parseBoolean(String raw) {
    if ("true".equalsIgnoreCase(raw)) {
      return Optional.of(true);
    }
    if ("false".equalsIgnoreCase(raw)) {
      return Optional.of(false);
    }
    return Optional.empty();
  }

  private static Optional<UUID> parseUuid(String raw) {
    try {
      return Optional.of(UUID.fromString(raw));
    } catch (IllegalArgumentException ignored) {
      return Optional.empty();
    }
  }

  @SuppressWarnings("unchecked")
  private static <T> T cast(Object value, Class<T> type) {
    return type.isPrimitive() ? (T) value : type.cast(value);
  }
}
