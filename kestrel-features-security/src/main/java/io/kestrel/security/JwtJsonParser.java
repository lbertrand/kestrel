package io.kestrel.security;

import java.util.Map;

import io.kestrel.media.MinimalJsonParser;

import org.jspecify.annotations.Nullable;

/**
 * Minimal, zero-reflection RFC 8259 JSON parser delegating to {@link MinimalJsonParser} for JWT
 * headers, claims, and JWKS payloads without coupling {@code kestrel-features-security} to JSON
 * media libraries.
 */
final class JwtJsonParser {

  private JwtJsonParser() {}

  static Map<String, @Nullable Object> parseObject(String json) {
    return MinimalJsonParser.parseObject(json);
  }

  static @Nullable Object parse(String json) {
    return MinimalJsonParser.parse(json);
  }
}
