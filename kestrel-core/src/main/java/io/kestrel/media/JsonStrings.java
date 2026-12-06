package io.kestrel.media;

import java.util.Objects;

/**
 * Shared zero-reflection RFC 8259 JSON string escaper using a nibble lookup table for control
 * characters.
 */
public final class JsonStrings {

  private static final char[] HEX_DIGITS = "0123456789abcdef".toCharArray();

  private JsonStrings() {}

  /** Returns {@code value} wrapped in double quotes with RFC 8259 character escaping. */
  public static String quote(String value) {
    Objects.requireNonNull(value, "value must not be null");
    StringBuilder sb = new StringBuilder(value.length() + 2);
    appendQuoted(sb, value);
    return sb.toString();
  }

  /** Appends {@code value} wrapped in double quotes with RFC 8259 character escaping. */
  public static void appendQuoted(StringBuilder sb, String value) {
    Objects.requireNonNull(sb, "sb must not be null");
    Objects.requireNonNull(value, "value must not be null");
    sb.append('"');
    for (int i = 0; i < value.length(); i++) {
      appendEscapedChar(sb, value.charAt(i));
    }
    sb.append('"');
  }

  private static void appendEscapedChar(StringBuilder sb, char c) {
    switch (c) {
      case '"' -> sb.append("\\\"");
      case '\\' -> sb.append("\\\\");
      case '\b' -> sb.append("\\b");
      case '\f' -> sb.append("\\f");
      case '\n' -> sb.append("\\n");
      case '\r' -> sb.append("\\r");
      case '\t' -> sb.append("\\t");
      default -> {
        if (c < 0x20) {
          sb.append("\\u00").append(HEX_DIGITS[(c >> 4) & 0xF]).append(HEX_DIGITS[c & 0xF]);
        } else {
          sb.append(c);
        }
      }
    }
  }
}
