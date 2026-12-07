package io.kestrel.http;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

import io.kestrel.KestrelRequest;

import org.jspecify.annotations.Nullable;

/**
 * Immutable HTTP {@code ETag} value object supporting strong/weak tags, SHA-256 content hashing,
 * and RFC 9110 {@code If-None-Match} weak comparison.
 */
public final class Etag {

  private static final HexFormat HEX = HexFormat.of();
  private static final int HASH_BYTES = 16;
  private static final MessageDigest SHA256_PROTOTYPE = createSha256();

  private final String rawTag;
  private final boolean weak;
  private final String formatted;

  private Etag(String rawTag, boolean weak) {
    this.rawTag = rawTag;
    this.weak = weak;
    this.formatted = weak ? "W/\"" + rawTag + "\"" : "\"" + rawTag + "\"";
  }

  /** Creates a strong entity tag ({@code "<tag>"}). */
  public static Etag strong(String tag) {
    return new Etag(validateTag(tag), false);
  }

  /** Creates a weak entity tag ({@code W/"<tag>"}). */
  public static Etag weak(String tag) {
    return new Etag(validateTag(tag), true);
  }

  static @Nullable Etag tryParse(@Nullable String headerValue) {
    if (headerValue == null || headerValue.isBlank()) {
      return null;
    }
    String trimmed = headerValue.trim();
    boolean weakTag = trimmed.startsWith("W/");
    String quoted = weakTag ? trimmed.substring(2) : trimmed;
    if (quoted.length() < 2
        || quoted.charAt(0) != '"'
        || quoted.charAt(quoted.length() - 1) != '"') {
      return null;
    }
    String raw = quoted.substring(1, quoted.length() - 1);
    return (raw.isBlank() || !isValidEntityTagChars(raw)) ? null : new Etag(raw, weakTag);
  }

  /** Computes a strong entity tag from the SHA-256 digest (first 16 bytes) of {@code body}. */
  public static Etag fromBytes(byte[] body) {
    Objects.requireNonNull(body, "body must not be null");
    return fromBytes(body, 0, body.length);
  }

  /**
   * Computes a strong entity tag from the SHA-256 digest (first 16 bytes) of {@code
   * body[offset..offset+length)}.
   */
  public static Etag fromBytes(byte[] body, int offset, int length) {
    Objects.requireNonNull(body, "body must not be null");
    Objects.checkFromIndexSize(offset, length, body.length);
    return new Etag(sha256Hex16(body, offset, length), false);
  }

  /** Computes a strong entity tag from the UTF-8 bytes of {@code body}. */
  public static Etag fromString(String body) {
    Objects.requireNonNull(body, "body must not be null");
    return fromBytes(body.getBytes(StandardCharsets.UTF_8));
  }

  /** Computes a weak entity tag from the SHA-256 digest (first 16 bytes) of {@code body}. */
  public static Etag weakFromBytes(byte[] body) {
    Objects.requireNonNull(body, "body must not be null");
    return weakFromBytes(body, 0, body.length);
  }

  /**
   * Computes a weak entity tag from the SHA-256 digest (first 16 bytes) of {@code
   * body[offset..offset+length)}.
   */
  public static Etag weakFromBytes(byte[] body, int offset, int length) {
    Objects.requireNonNull(body, "body must not be null");
    Objects.checkFromIndexSize(offset, length, body.length);
    return new Etag(sha256Hex16(body, offset, length), true);
  }

  /** Computes a weak entity tag from the UTF-8 bytes of {@code body}. */
  public static Etag weakFromString(String body) {
    Objects.requireNonNull(body, "body must not be null");
    return weakFromBytes(body.getBytes(StandardCharsets.UTF_8));
  }

  /** Returns the formatted header value (e.g., {@code "abc"} or {@code W/"abc"}). */
  public String value() {
    return formatted;
  }

  /** Returns the unquoted entity tag token. */
  public String rawTag() {
    return rawTag;
  }

  /** Returns whether this is a weak entity tag ({@code W/...}). */
  public boolean isWeak() {
    return weak;
  }

  /**
   * Evaluates {@code If-None-Match} on {@code request} against this {@link Etag} using RFC 9110
   * weak comparison.
   *
   * @param request Incoming request.
   * @return {@code true} if {@code If-None-Match} matches this tag (or {@code *}).
   */
  public boolean matches(KestrelRequest request) {
    Objects.requireNonNull(request, "request must not be null");
    for (String header : request.headers(HttpHeaderNames.IF_NONE_MATCH)) {
      if (matchesIfNoneMatch(header)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Evaluates a raw {@code If-None-Match} header value against this {@link Etag} using RFC 9110
   * weak comparison.
   */
  public boolean matchesIfNoneMatch(@Nullable String headerValue) {
    if (headerValue == null || headerValue.isBlank()) {
      return false;
    }
    int len = headerValue.length();
    int start = 0;
    boolean inQuotes = false;
    for (int i = 0; i < len; i++) {
      char c = headerValue.charAt(i);
      if (c == '"') {
        inQuotes = !inQuotes;
      } else if (c == ',' && !inQuotes) {
        if (matchesRange(headerValue, start, i)) {
          return true;
        }
        start = i + 1;
      }
    }
    return matchesRange(headerValue, start, len);
  }

  private boolean matchesRange(String headerValue, int start, int end) {
    int left = trimLeft(headerValue, start, end);
    int right = trimRight(headerValue, left, end);
    if (left >= right) {
      return false;
    }
    if (right - left == 1 && headerValue.charAt(left) == '*') {
      return true;
    }
    int tagStart = stripWeakPrefix(headerValue, left, right);
    return matchesQuotedTag(headerValue, tagStart, right);
  }

  private static int stripWeakPrefix(String value, int left, int right) {
    if (left + 1 < right && value.charAt(left) == 'W' && value.charAt(left + 1) == '/') {
      return left + 2;
    }
    return left;
  }

  private boolean matchesQuotedTag(String value, int left, int right) {
    if (right - left < 2 || value.charAt(left) != '"' || value.charAt(right - 1) != '"') {
      return false;
    }
    int tagLen = right - left - 2;
    return tagLen == rawTag.length() && value.regionMatches(left + 1, rawTag, 0, tagLen);
  }

  private static int trimLeft(String s, int left, int right) {
    while (left < right && s.charAt(left) <= ' ') {
      left++;
    }
    return left;
  }

  private static int trimRight(String s, int left, int right) {
    while (right > left && s.charAt(right - 1) <= ' ') {
      right--;
    }
    return right;
  }

  @Override
  public String toString() {
    return formatted;
  }

  @Override
  public boolean equals(@Nullable Object obj) {
    return this == obj || (obj instanceof Etag other && formatted.equals(other.formatted));
  }

  @Override
  public int hashCode() {
    return formatted.hashCode();
  }

  private static String validateTag(String tag) {
    if (tag == null || tag.isBlank()) {
      throw new IllegalArgumentException("ETag value must not be null or blank");
    }
    String trimmed = tag.trim();
    if (!isValidEntityTagChars(trimmed)) {
      throw new IllegalArgumentException(
          "ETag value contains invalid characters per RFC 9110 etagc");
    }
    return trimmed;
  }

  private static boolean isValidEntityTagChars(String value) {
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      if (!(c == 0x21 || (c >= 0x23 && c <= 0x7E) || c >= 0x80)) {
        return false;
      }
    }
    return true;
  }

  private static String sha256Hex16(byte[] body, int offset, int length) {
    MessageDigest digest = cloneSha256();
    digest.update(body, offset, length);
    return HEX.formatHex(digest.digest(), 0, HASH_BYTES);
  }

  private static MessageDigest cloneSha256() {
    try {
      return (MessageDigest) SHA256_PROTOTYPE.clone();
    } catch (CloneNotSupportedException e) {
      return createSha256();
    }
  }

  private static MessageDigest createSha256() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    }
  }
}
