package io.kestrel;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;

import io.kestrel.exception.ConstraintViolation;
import io.kestrel.exception.MediaMappingException;
import io.kestrel.exception.PayloadTooLargeException;
import io.kestrel.media.JsonStrings;
import io.kestrel.media.MediaCodec;

/**
 * Zero-reflection RFC 9457 {@link MediaCodec} for {@link ProblemDetail} ({@code
 * application/problem+json}).
 */
final class ProblemDetailCodec implements MediaCodec<ProblemDetail> {

  static final ProblemDetailCodec INSTANCE = new ProblemDetailCodec();
  private static final int MAX_PROBLEM_BYTES = 1_048_576;
  private static final int MAX_EXTENSION_DEPTH = 32;

  private ProblemDetailCodec() {}

  @Override
  public String contentType() {
    return MimeTypes.APPLICATION_PROBLEM_JSON;
  }

  @Override
  public ProblemDetail read(InputStream in) {
    Objects.requireNonNull(in, "in must not be null");
    try {
      String raw = new String(readBounded(in), StandardCharsets.UTF_8);
      return ProblemDetailJsonParser.parse(raw);
    } catch (IOException e) {
      throw new MediaMappingException("Failed to read ProblemDetail JSON", e);
    }
  }

  private static byte[] readBounded(InputStream in) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream(256);
    byte[] buf = new byte[4096];
    int total = 0;
    int n;
    while ((n = in.read(buf)) != -1) {
      total += n;
      if (total > MAX_PROBLEM_BYTES) {
        throw new PayloadTooLargeException(
            "ProblemDetail payload exceeds maximum of " + MAX_PROBLEM_BYTES + " bytes");
      }
      out.write(buf, 0, n);
    }
    return out.toByteArray();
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
      appendValue(json, entry.getValue(), 0);
    }
    json.append('}');
    try {
      out.write(json.toString().getBytes(StandardCharsets.UTF_8));
    } catch (IOException e) {
      throw MediaMappingException.serverWrite("Failed to write ProblemDetail JSON", e);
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

  private static void appendValue(StringBuilder json, Object value, int depth) {
    if (depth > MAX_EXTENSION_DEPTH) {
      throw new IllegalArgumentException(
          "ProblemDetail extension nesting depth exceeds maximum of " + MAX_EXTENSION_DEPTH);
    }
    switch (value) {
      case null -> json.append("null");
      case String s -> appendJsonString(json, s);
      case Boolean b -> json.append(b.booleanValue());
      case Number n -> appendNumber(json, n);
      case ConstraintViolation cv -> appendViolation(json, cv);
      case Iterable<?> items -> appendArray(json, items, depth + 1);
      case Map<?, ?> map -> appendMap(json, map, depth + 1);
      default -> appendJsonString(json, String.valueOf(value));
    }
  }

  private static void appendNumber(StringBuilder json, Number number) {
    if ((number instanceof Double d && !Double.isFinite(d))
        || (number instanceof Float f && !Float.isFinite(f))) {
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

  private static void appendArray(StringBuilder json, Iterable<?> items, int depth) {
    json.append('[');
    boolean first = true;
    for (Object item : items) {
      if (!first) {
        json.append(',');
      }
      first = false;
      appendValue(json, item, depth);
    }
    json.append(']');
  }

  private static void appendMap(StringBuilder json, Map<?, ?> map, int depth) {
    json.append('{');
    boolean first = true;
    for (var entry : map.entrySet()) {
      if (!first) {
        json.append(',');
      }
      first = false;
      appendJsonString(json, String.valueOf(entry.getKey()));
      json.append(':');
      appendValue(json, entry.getValue(), depth);
    }
    json.append('}');
  }

  private static void appendJsonString(StringBuilder json, String text) {
    JsonStrings.appendQuoted(json, text);
  }
}
