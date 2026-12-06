package io.kestrel.media;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

/**
 * Strict, zero-reflection, depth-bounded RFC 8259 JSON parser returning standard Java collections
 * and primitives ({@link Map}, {@link List}, {@link String}, {@link Long}, {@link Double}, {@link
 * Boolean}, or {@code null}).
 */
public final class MinimalJsonParser {

  private static final int MAX_DEPTH = 32;

  private final String input;
  private int pos;

  private MinimalJsonParser(String input) {
    this.input = input;
  }

  /**
   * Parses a JSON object string into an ordered {@link Map}, throwing {@link
   * IllegalArgumentException} if malformed or if the root value is not a JSON object.
   */
  @SuppressWarnings("unchecked")
  public static Map<String, @Nullable Object> parseObject(String json) {
    Object parsed = parse(json);
    if (!(parsed instanceof Map<?, ?> map)) {
      throw new IllegalArgumentException("Expected JSON object");
    }
    return (Map<String, @Nullable Object>) map;
  }

  /**
   * Parses any RFC 8259 JSON value, throwing {@link IllegalArgumentException} if malformed or
   * exceeding maximum nesting depth.
   */
  public static @Nullable Object parse(String json) {
    if (json == null || json.isBlank()) {
      throw new IllegalArgumentException("JSON input must not be blank");
    }
    MinimalJsonParser parser = new MinimalJsonParser(json);
    parser.skipWhitespace();
    Object value = parser.readValue(0);
    parser.skipWhitespace();
    if (parser.pos != parser.input.length()) {
      throw new IllegalArgumentException("Unexpected trailing JSON content at index " + parser.pos);
    }
    return value;
  }

  private @Nullable Object readValue(int depth) {
    if (depth > MAX_DEPTH) {
      throw new IllegalArgumentException("JSON nesting depth exceeds maximum of " + MAX_DEPTH);
    }
    skipWhitespace();
    if (pos >= input.length()) {
      throw new IllegalArgumentException("Unexpected end of JSON input");
    }
    char ch = input.charAt(pos);
    return switch (ch) {
      case '{' -> readObject(depth + 1);
      case '[' -> readArray(depth + 1);
      case '"' -> readString();
      case 't' -> readLiteral("true", true);
      case 'f' -> readLiteral("false", false);
      case 'n' -> readLiteral("null", null);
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
      map.put(key, readValue(depth));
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
      char ch = input.charAt(pos++);
      if (ch == '"') {
        return sb.toString();
      }
      if (ch == '\\') {
        sb.append(readEscape());
      } else if (ch < 0x20) {
        throw new IllegalArgumentException("Unescaped control character in JSON string");
      } else {
        sb.append(ch);
      }
    }
    throw new IllegalArgumentException("Unterminated JSON string");
  }

  private char readEscape() {
    if (pos >= input.length()) {
      throw new IllegalArgumentException("Unterminated escape sequence");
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
      default -> throw new IllegalArgumentException("Invalid escape sequence '\\" + esc + "'");
    };
  }

  private char readUnicodeEscape() {
    if (pos + 4 > input.length()) {
      throw new IllegalArgumentException("Invalid unicode escape");
    }
    String hex = input.substring(pos, pos + 4);
    pos += 4;
    try {
      return (char) Integer.parseInt(hex, 16);
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException("Invalid unicode escape \\u" + hex, e);
    }
  }

  private @Nullable Object readLiteral(String literal, @Nullable Object value) {
    if (!input.startsWith(literal, pos)) {
      throw new IllegalArgumentException("Invalid JSON literal at index " + pos);
    }
    pos += literal.length();
    return value;
  }

  private Number readNumber() {
    int start = pos;
    if (peek('-')) {
      pos++;
    }
    readIntegerPart();
    boolean hasFraction = readFractionIfPresent();
    boolean hasExponent = readExponentIfPresent();
    String token = input.substring(start, pos);
    try {
      if (hasFraction || hasExponent) {
        return Double.valueOf(Double.parseDouble(token));
      }
      return Long.valueOf(Long.parseLong(token));
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException("Invalid JSON number: " + token, e);
    }
  }

  private void readIntegerPart() {
    if (pos >= input.length()) {
      throw new IllegalArgumentException("Expected digit in JSON number at index " + pos);
    }
    char first = input.charAt(pos);
    if (first == '0') {
      pos++;
      if (pos < input.length() && isAsciiDigit(input.charAt(pos))) {
        throw new IllegalArgumentException("Leading zeros are not permitted in JSON numbers");
      }
      return;
    }
    readDigits();
  }

  private void readDigits() {
    int digitStart = pos;
    while (pos < input.length() && isAsciiDigit(input.charAt(pos))) {
      pos++;
    }
    if (pos == digitStart) {
      throw new IllegalArgumentException("Expected digit in JSON number at index " + pos);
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

  private static boolean isAsciiDigit(char ch) {
    return ch >= '0' && ch <= '9';
  }

  private void skipWhitespace() {
    while (pos < input.length()) {
      char c = input.charAt(pos);
      if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
        pos++;
      } else {
        break;
      }
    }
  }

  private void expect(char expected) {
    if (pos >= input.length() || input.charAt(pos) != expected) {
      throw new IllegalArgumentException("Expected '" + expected + "' at index " + pos);
    }
    pos++;
  }

  private boolean peek(char ch) {
    return pos < input.length() && input.charAt(pos) == ch;
  }
}
