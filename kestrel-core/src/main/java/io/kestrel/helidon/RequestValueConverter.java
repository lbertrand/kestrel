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
      return Optional.of(cast(raw));
    }
    if (type == Boolean.class || type == boolean.class) {
      return parseBoolean(raw);
    }
    if (type == UUID.class) {
      return parseUuid(raw);
    }
    Function<String, Object> parser = NUMERIC_PARSERS.get(type);
    if (parser != null) {
      return parseNumeric(raw, parser);
    }
    throw new IllegalArgumentException("Unsupported request parameter type: " + type.getName());
  }

  private static <T> Optional<T> parseNumeric(String raw, Function<String, Object> parser) {
    try {
      return Optional.of(cast(parser.apply(raw)));
    } catch (NumberFormatException ignored) {
      return Optional.empty();
    }
  }

  private static <T> Optional<T> parseBoolean(String raw) {
    if ("true".equalsIgnoreCase(raw)) {
      return Optional.of(cast(Boolean.TRUE));
    }
    if ("false".equalsIgnoreCase(raw)) {
      return Optional.of(cast(Boolean.FALSE));
    }
    return Optional.empty();
  }

  private static <T> Optional<T> parseUuid(String raw) {
    try {
      return Optional.of(cast(UUID.fromString(raw)));
    } catch (IllegalArgumentException ignored) {
      return Optional.empty();
    }
  }

  @SuppressWarnings("unchecked")
  private static <T> T cast(Object value) {
    return (T) value;
  }
}
