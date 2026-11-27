package io.kestrel;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.kestrel.exception.MediaMappingException;

import org.jspecify.annotations.Nullable;

/** Zero-reflection recursive-descent RFC 8259 parser for {@link ProblemDetail} payloads. */
final class ProblemDetailJsonParser {

  private final String input;
  private int pos;

  private ProblemDetailJsonParser(String input) {
    this.input = input;
  }

  static ProblemDetail parse(String raw) {
    if (raw == null || raw.isBlank()) {
      throw new MediaMappingException("ProblemDetail JSON payload must not be blank");
    }
    ProblemDetailJsonParser parser = new ProblemDetailJsonParser(raw);
    parser.skipWhitespace();
    Map<String, @Nullable Object> root = parser.parseObject();
    parser.skipWhitespace();
    if (parser.pos < parser.input.length()) {
      throw parser.error("Unexpected trailing content");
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

  private Map<String, @Nullable Object> parseObject() {
    expect('{');
    skipWhitespace();
    Map<String, @Nullable Object> map = new LinkedHashMap<>();
    if (peek('}')) {
      pos++;
      return map;
    }
    while (true) {
      skipWhitespace();
      final String key = parseString();
      skipWhitespace();
      expect(':');
      skipWhitespace();
      map.put(key, parseValue());
      skipWhitespace();
      if (peek(',')) {
        pos++;
        continue;
      }
      if (peek('}')) {
        pos++;
        return map;
      }
      throw error("Expected ',' or '}' in JSON object");
    }
  }

  private List<@Nullable Object> parseArray() {
    expect('[');
    skipWhitespace();
    List<@Nullable Object> list = new ArrayList<>();
    if (peek(']')) {
      pos++;
      return list;
    }
    while (true) {
      skipWhitespace();
      list.add(parseValue());
      skipWhitespace();
      if (peek(',')) {
        pos++;
        continue;
      }
      if (peek(']')) {
        pos++;
        return list;
      }
      throw error("Expected ',' or ']' in JSON array");
    }
  }

  private @Nullable Object parseValue() {
    if (pos >= input.length()) {
      throw error("Unexpected end of JSON input");
    }
    char ch = input.charAt(pos);
    return switch (ch) {
      case '"' -> parseString();
      case '{' -> parseObject();
      case '[' -> parseArray();
      case 't' -> parseLiteral("true", true);
      case 'f' -> parseLiteral("false", false);
      case 'n' -> parseLiteral("null", null);
      default -> parseNumber();
    };
  }

  private String parseString() {
    expect('"');
    StringBuilder sb = new StringBuilder();
    while (pos < input.length()) {
      char ch = input.charAt(pos++);
      if (ch == '"') {
        return sb.toString();
      }
      if (ch == '\\') {
        sb.append(parseEscape());
      } else if (ch < 0x20) {
        throw error("Unescaped control character in JSON string");
      } else {
        sb.append(ch);
      }
    }
    throw error("Unterminated JSON string");
  }

  private char parseEscape() {
    if (pos >= input.length()) {
      throw error("Unterminated escape sequence");
    }
    char esc = input.charAt(pos++);
    return switch (esc) {
      case '"', '\\', '/' -> esc;
      case 'b' -> '\b';
      case 'f' -> '\f';
      case 'n' -> '\n';
      case 'r' -> '\r';
      case 't' -> '\t';
      case 'u' -> parseUnicodeEscape();
      default -> throw error("Invalid escape sequence '\\" + esc + "'");
    };
  }

  private char parseUnicodeEscape() {
    if (pos + 4 > input.length()) {
      throw error("Invalid unicode escape");
    }
    String hex = input.substring(pos, pos + 4);
    pos += 4;
    try {
      return (char) Integer.parseInt(hex, 16);
    } catch (NumberFormatException e) {
      throw new MediaMappingException("Invalid unicode escape \\u" + hex, e);
    }
  }

  private @Nullable Object parseLiteral(String literal, @Nullable Object value) {
    if (!input.startsWith(literal, pos)) {
      throw error("Invalid JSON literal");
    }
    pos += literal.length();
    return value;
  }

  private Number parseNumber() {
    int start = pos;
    if (peek('-')) {
      pos++;
    }
    readDigits();
    boolean hasFraction = readFractionIfPresent();
    boolean hasExponent = readExponentIfPresent();
    boolean decimal = hasFraction || hasExponent;
    String token = input.substring(start, pos);
    try {
      if (decimal) {
        return Double.valueOf(Double.parseDouble(token));
      }
      return Long.valueOf(Long.parseLong(token));
    } catch (NumberFormatException e) {
      throw new MediaMappingException("Invalid JSON number: " + token, e);
    }
  }

  private void readDigits() {
    int digitStart = pos;
    while (pos < input.length() && Character.isDigit(input.charAt(pos))) {
      pos++;
    }
    if (pos == digitStart) {
      throw error("Expected digit in JSON number");
    }
  }

  private boolean readFractionIfPresent() {
    if (!peek('.')) {
      return false;
    }
    pos++;
    readDigits();
    return true;
  }

  private boolean readExponentIfPresent() {
    if (!peek('e') && !peek('E')) {
      return false;
    }
    pos++;
    if (peek('+') || peek('-')) {
      pos++;
    }
    readDigits();
    return true;
  }

  private void skipWhitespace() {
    while (pos < input.length() && Character.isWhitespace(input.charAt(pos))) {
      pos++;
    }
  }

  private void expect(char expected) {
    if (pos >= input.length() || input.charAt(pos) != expected) {
      throw error("Expected '" + expected + "'");
    }
    pos++;
  }

  private boolean peek(char ch) {
    return pos < input.length() && input.charAt(pos) == ch;
  }

  private MediaMappingException error(String message) {
    return new MediaMappingException(message + " at index " + pos);
  }
}
