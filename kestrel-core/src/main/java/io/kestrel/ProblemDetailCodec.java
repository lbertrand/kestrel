package io.kestrel;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;

import io.kestrel.exception.ConstraintViolation;
import io.kestrel.exception.MediaMappingException;
import io.kestrel.media.MediaCodec;

/**
 * Zero-reflection RFC 9457 {@link MediaCodec} for {@link ProblemDetail} ({@code
 * application/problem+json}).
 */
final class ProblemDetailCodec implements MediaCodec<ProblemDetail> {

  static final ProblemDetailCodec INSTANCE = new ProblemDetailCodec();

  private ProblemDetailCodec() {}

  @Override
  public String contentType() {
    return MimeTypes.APPLICATION_PROBLEM_JSON;
  }

  @Override
  public ProblemDetail read(InputStream in) {
    Objects.requireNonNull(in, "in must not be null");
    try {
      String raw = new String(in.readAllBytes(), StandardCharsets.UTF_8);
      return ProblemDetailJsonParser.parse(raw);
    } catch (IOException e) {
      throw new MediaMappingException("Failed to read ProblemDetail JSON", e);
    }
  }

  @Override
  public void write(ProblemDetail value, OutputStream out) {
    Objects.requireNonNull(value, "value must not be null");
    Objects.requireNonNull(out, "out must not be null");
    StringBuilder json = new StringBuilder(160);
    json.append('{');
    appendMember(json, "type", value.type(), false);
    appendMember(json, "title", value.title(), true);
    json.append(",\"status\":").append(value.status());
    if (value.detail() != null) {
      appendMember(json, "detail", value.detail(), true);
    }
    if (value.instance() != null) {
      appendMember(json, "instance", value.instance(), true);
    }
    for (var entry : value.extensions().entrySet()) {
      json.append(',');
      appendJsonString(json, entry.getKey());
      json.append(':');
      appendValue(json, entry.getValue());
    }
    json.append('}');
    try {
      out.write(json.toString().getBytes(StandardCharsets.UTF_8));
    } catch (IOException e) {
      throw new MediaMappingException("Failed to write ProblemDetail JSON", e);
    }
  }

  private static void appendMember(
      StringBuilder json, String name, String value, boolean leadingComma) {
    if (leadingComma) {
      json.append(',');
    }
    appendJsonString(json, name);
    json.append(':');
    appendJsonString(json, value);
  }

  private static void appendValue(StringBuilder json, Object value) {
    switch (value) {
      case null -> json.append("null");
      case String s -> appendJsonString(json, s);
      case Boolean b -> json.append(b.booleanValue());
      case Number n -> appendNumber(json, n);
      case ConstraintViolation cv -> appendViolation(json, cv);
      case Iterable<?> items -> appendArray(json, items);
      case Map<?, ?> map -> appendMap(json, map);
      default -> appendJsonString(json, String.valueOf(value));
    }
  }

  private static void appendNumber(StringBuilder json, Number number) {
    if ((number instanceof Double d && (!Double.isFinite(d)))
        || (number instanceof Float f && (!Float.isFinite(f)))) {
      json.append("null");
      return;
    }
    json.append(number);
  }

  private static void appendViolation(StringBuilder json, ConstraintViolation cv) {
    json.append('{');
    appendMember(json, "field", cv.field(), false);
    appendMember(json, "message", cv.message(), true);
    if (cv.rule() != null) {
      appendMember(json, "rule", cv.rule(), true);
    }
    json.append('}');
  }

  private static void appendArray(StringBuilder json, Iterable<?> items) {
    json.append('[');
    boolean first = true;
    for (Object item : items) {
      if (!first) {
        json.append(',');
      }
      first = false;
      appendValue(json, item);
    }
    json.append(']');
  }

  private static void appendMap(StringBuilder json, Map<?, ?> map) {
    json.append('{');
    boolean first = true;
    for (var entry : map.entrySet()) {
      if (!first) {
        json.append(',');
      }
      first = false;
      appendJsonString(json, String.valueOf(entry.getKey()));
      json.append(':');
      appendValue(json, entry.getValue());
    }
    json.append('}');
  }

  private static void appendJsonString(StringBuilder json, String text) {
    json.append('"');
    for (int i = 0; i < text.length(); i++) {
      appendEscapedChar(json, text.charAt(i));
    }
    json.append('"');
  }

  private static void appendEscapedChar(StringBuilder json, char ch) {
    switch (ch) {
      case '"' -> json.append("\\\"");
      case '\\' -> json.append("\\\\");
      case '\b' -> json.append("\\b");
      case '\f' -> json.append("\\f");
      case '\n' -> json.append("\\n");
      case '\r' -> json.append("\\r");
      case '\t' -> json.append("\\t");
      default -> {
        if (ch < 0x20) {
          json.append(String.format("\\u%04x", (int) ch));
        } else {
          json.append(ch);
        }
      }
    }
  }
}
