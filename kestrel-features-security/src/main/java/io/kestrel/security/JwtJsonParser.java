package io.kestrel.security;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

/**
 * Minimal, zero-reflection RFC 8259 JSON parser used internally for JWT headers, claims, and JWKS
 * payloads without coupling {@code kestrel-features-security} to JSON media libraries.
 */
final class JwtJsonParser {

  private final String input;
  private int pos;

  private JwtJsonParser(String input) {
    this.input = input;
  }

  @SuppressWarnings("unchecked")
  static Map<String, @Nullable Object> parseObject(String json) {
    Object parsed = parse(json);
    if (!(parsed instanceof Map<?, ?> map)) {
      throw new IllegalArgumentException("Expected JSON object");
    }
    return (Map<String, @Nullable Object>) map;
  }

  static @Nullable Object parse(String json) {
    if (json == null || json.isBlank()) {
      throw new IllegalArgumentException("JSON input must not be blank");
    }
    JwtJsonParser parser = new JwtJsonParser(json);
    parser.skipWhitespace();
    Object value = parser.readValue(0);
    parser.skipWhitespace();
    if (parser.pos != parser.input.length()) {
      throw new IllegalArgumentException("Unexpected trailing JSON content at index " + parser.pos);
    }
    return value;
  }

  private static final int MAX_DEPTH = 32;

  private @Nullable Object readValue(int depth) {
    if (depth > MAX_DEPTH) {
      throw new IllegalArgumentException("JSON nesting depth exceeds maximum of " + MAX_DEPTH);
    }
    skipWhitespace();
    if (pos >= input.length()) {
      throw new IllegalArgumentException("Unexpected end of JSON");
    }
    char c = input.charAt(pos);
    return switch (c) {
      case '{' -> readObject(depth + 1);
      case '[' -> readArray(depth + 1);
      case '"' -> readString();
      case 't', 'f' -> readBoolean();
      case 'n' -> readNull();
      default -> readNumber();
    };
  }

  private Map<String, @Nullable Object> readObject(int depth) {
    expect('{');
    Map<String, @Nullable Object> map = new LinkedHashMap<>();
    skipWhitespace();
    if (peek('}')) {
      pos++;
      return map;
    }
    while (true) {
      skipWhitespace();
      String key = readString();
      skipWhitespace();
      expect(':');
      Object val = readValue(depth);
      map.put(key, val);
      skipWhitespace();
      if (peek(',')) {
        pos++;
      } else if (peek('}')) {
        pos++;
        return map;
      } else {
        throw new IllegalArgumentException("Expected ',' or '}' at index " + pos);
      }
    }
  }

  private List<@Nullable Object> readArray(int depth) {
    expect('[');
    List<@Nullable Object> list = new ArrayList<>();
    skipWhitespace();
    if (peek(']')) {
      pos++;
      return list;
    }
    while (true) {
      list.add(readValue(depth));
      skipWhitespace();
      if (peek(',')) {
        pos++;
      } else if (peek(']')) {
        pos++;
        return list;
      } else {
        throw new IllegalArgumentException("Expected ',' or ']' at index " + pos);
      }
    }
  }

  private String readString() {
    expect('"');
    StringBuilder sb = new StringBuilder();
    while (pos < input.length()) {
      char c = input.charAt(pos++);
      if (c == '"') {
        return sb.toString();
      }
      if (c == '\\') {
        sb.append(readEscape());
      } else {
        sb.append(c);
      }
    }
    throw new IllegalArgumentException("Unterminated JSON string");
  }

  private char readEscape() {
    if (pos >= input.length()) {
      throw new IllegalArgumentException("Unterminated JSON escape");
    }
    char esc = input.charAt(pos++);
    return switch (esc) {
      case '"', '\\', '/' -> esc;
      case 'b' -> '\b';
      case 'f' -> '\f';
      case 'n' -> '\n';
      case 'r' -> '\r';
      case 't' -> '\t';
      case 'u' -> readUnicodeEscape();
      default -> throw new IllegalArgumentException("Invalid JSON escape: \\" + esc);
    };
  }

  private char readUnicodeEscape() {
    if (pos + 4 > input.length()) {
      throw new IllegalArgumentException("Invalid unicode escape at index " + pos);
    }
    String hex = input.substring(pos, pos + 4);
    pos += 4;
    return (char) Integer.parseInt(hex, 16);
  }

  private Boolean readBoolean() {
    if (input.startsWith("true", pos)) {
      pos += 4;
      return Boolean.TRUE;
    }
    if (input.startsWith("false", pos)) {
      pos += 5;
      return Boolean.FALSE;
    }
    throw new IllegalArgumentException("Invalid JSON boolean at index " + pos);
  }

  private @Nullable Object readNull() {
    if (input.startsWith("null", pos)) {
      pos += 4;
      return null;
    }
    throw new IllegalArgumentException("Invalid JSON null at index " + pos);
  }

  private Number readNumber() {
    int start = pos;
    boolean isDecimal = false;
    while (pos < input.length()) {
      char c = input.charAt(pos);
      if (c == '.' || c == 'e' || c == 'E') {
        isDecimal = true;
      }
      if (isNumberChar(c)) {
        pos++;
      } else {
        break;
      }
    }
    if (pos == start) {
      throw new IllegalArgumentException("Unexpected character at index " + pos);
    }
    String raw = input.substring(start, pos);
    if (isDecimal) {
      return Double.valueOf(raw);
    }
    return Long.valueOf(raw);
  }

  private static boolean isNumberChar(char c) {
    return (c >= '0' && c <= '9') || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E';
  }

  private void skipWhitespace() {
    while (pos < input.length() && Character.isWhitespace(input.charAt(pos))) {
      pos++;
    }
  }

  private void expect(char expected) {
    if (pos >= input.length() || input.charAt(pos) != expected) {
      throw new IllegalArgumentException("Expected '" + expected + "' at index " + pos);
    }
    pos++;
  }

  private boolean peek(char c) {
    return pos < input.length() && input.charAt(pos) == c;
  }
}
