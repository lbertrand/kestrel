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
    return raw.isBlank() ? null : new Etag(raw, weakTag);
  }

  /** Computes a strong entity tag from the SHA-256 digest (first 16 bytes) of {@code body}. */
  public static Etag fromBytes(byte[] body) {
    Objects.requireNonNull(body, "body must not be null");
    return new Etag(sha256Hex16(body), false);
  }

  /** Computes a strong entity tag from the UTF-8 bytes of {@code body}. */
  public static Etag fromString(String body) {
    Objects.requireNonNull(body, "body must not be null");
    return fromBytes(body.getBytes(StandardCharsets.UTF_8));
  }

  /** Computes a weak entity tag from the SHA-256 digest (first 16 bytes) of {@code body}. */
  public static Etag weakFromBytes(byte[] body) {
    Objects.requireNonNull(body, "body must not be null");
    return new Etag(sha256Hex16(body), true);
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
    for (String token : headerValue.split(",", -1)) {
      if (matchesToken(token.trim())) {
        return true;
      }
    }
    return false;
  }

  private boolean matchesToken(String token) {
    if ("*".equals(token)) {
      return true;
    }
    String normalized = token.startsWith("W/") ? token.substring(2) : token;
    if (normalized.length() >= 2
        && normalized.charAt(0) == '"'
        && normalized.charAt(normalized.length() - 1) == '"') {
      String candidate = normalized.substring(1, normalized.length() - 1);
      return rawTag.equals(candidate);
    }
    return false;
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
    if (trimmed.indexOf('"') >= 0 || trimmed.indexOf('\r') >= 0 || trimmed.indexOf('\n') >= 0) {
      throw new IllegalArgumentException("ETag value must not contain quotes or line breaks");
    }
    return trimmed;
  }

  private static String sha256Hex16(byte[] body) {
    try {
      byte[] digest = MessageDigest.getInstance("SHA-256").digest(body);
      return HEX.formatHex(digest, 0, HASH_BYTES);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    }
  }
}
