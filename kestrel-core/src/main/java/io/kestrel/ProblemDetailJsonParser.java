package io.kestrel;

import java.util.LinkedHashMap;
import java.util.Map;

import io.kestrel.exception.MediaMappingException;
import io.kestrel.media.MinimalJsonParser;

import org.jspecify.annotations.Nullable;

/** Zero-reflection RFC 9457 parser for {@link ProblemDetail} payloads. */
final class ProblemDetailJsonParser {

  private ProblemDetailJsonParser() {}

  static ProblemDetail parse(String raw) {
    if (raw == null || raw.isBlank()) {
      throw new MediaMappingException("ProblemDetail JSON payload must not be blank");
    }
    final Map<String, @Nullable Object> root;
    try {
      root = MinimalJsonParser.parseObject(raw);
    } catch (IllegalArgumentException e) {
      throw new MediaMappingException("Invalid ProblemDetail JSON: " + e.getMessage(), e);
    }
    return toProblemDetail(root);
  }

  private static ProblemDetail toProblemDetail(Map<String, @Nullable Object> root) {
    String type = asOptionalString(root.get("type"), "type");
    String title = asRequiredString(root.get("title"), "title");
    int status = asRequiredStatus(root.get("status"));
    String detail = asOptionalString(root.get("detail"), "detail");
    String instance = asOptionalString(root.get("instance"), "instance");

    Map<String, @Nullable Object> extensions = new LinkedHashMap<>();
    for (var entry : root.entrySet()) {
      String key = entry.getKey();
      if (!"type".equals(key)
          && !"title".equals(key)
          && !"status".equals(key)
          && !"detail".equals(key)
          && !"instance".equals(key)) {
        extensions.put(key, entry.getValue());
      }
    }
    try {
      return new ProblemDetail(
          type == null ? "" : type, title, status, detail, instance, extensions);
    } catch (IllegalArgumentException e) {
      throw new MediaMappingException("Invalid ProblemDetail fields: " + e.getMessage(), e);
    }
  }

  private static String asRequiredString(@Nullable Object value, String field) {
    if (!(value instanceof String s) || s.isBlank()) {
      throw new MediaMappingException("ProblemDetail missing required string '" + field + "'");
    }
    return s;
  }

  private static @Nullable String asOptionalString(@Nullable Object value, String field) {
    if (value == null) {
      return null;
    }
    if (value instanceof String s) {
      return s;
    }
    throw new MediaMappingException("ProblemDetail field '" + field + "' must be a string");
  }

  private static int asRequiredStatus(@Nullable Object value) {
    if (!(value instanceof Long l)) {
      throw new MediaMappingException("ProblemDetail missing integer 'status'");
    }
    if (l < 100 || l > 599) {
      throw new MediaMappingException("ProblemDetail 'status' out of range: " + l);
    }
    return l.intValue();
  }
}
