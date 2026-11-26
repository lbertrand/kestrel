package io.kestrel.security;

import org.jspecify.annotations.Nullable;

/**
 * Zero-regex, segment-aware {@code ':'}-delimited wildcard permission matcher.
 *
 * <p>Supports {@code "*"} (matches any non-blank permission), trailing {@code "prefix:*"} (matches
 * any permission under {@code prefix:}), and per-segment {@code "*"} (for example {@code
 * "orders:*:read"} matches {@code "orders:123:read"}).
 */
final class PermissionMatcher {

  private PermissionMatcher() {}

  static boolean matches(@Nullable String granted, @Nullable String required) {
    if (granted == null || required == null || granted.isBlank() || required.isBlank()) {
      return false;
    }
    if ("*".equals(granted) || granted.equals(required)) {
      return true;
    }
    if (granted.endsWith(":*")) {
      String prefix = granted.substring(0, granted.length() - 1);
      if (required.startsWith(prefix)) {
        return true;
      }
    }
    if (granted.indexOf('*') < 0) {
      return false;
    }
    return matchesSegments(granted, required);
  }

  private static boolean matchesSegments(String granted, String required) {
    String[] grantedParts = granted.split(":", -1);
    String[] requiredParts = required.split(":", -1);
    if (grantedParts.length != requiredParts.length) {
      return false;
    }
    for (int i = 0; i < grantedParts.length; i++) {
      String g = grantedParts[i];
      if (!"*".equals(g) && !g.equals(requiredParts[i])) {
        return false;
      }
    }
    return true;
  }
}
