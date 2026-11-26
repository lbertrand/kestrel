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
    int grantedStart = 0;
    int requiredStart = 0;
    int grantedLen = granted.length();
    int requiredLen = required.length();
    while (true) {
      int grantedColon = granted.indexOf(':', grantedStart);
      int requiredColon = required.indexOf(':', requiredStart);
      int grantedEnd = grantedColon < 0 ? grantedLen : grantedColon;
      int requiredEnd = requiredColon < 0 ? requiredLen : requiredColon;
      if (!matchesSegment(
          granted, grantedStart, grantedEnd, required, requiredStart, requiredEnd)) {
        return false;
      }
      boolean grantedHasMore = grantedColon >= 0;
      boolean requiredHasMore = requiredColon >= 0;
      if (grantedHasMore != requiredHasMore) {
        return false;
      }
      if (!grantedHasMore) {
        return true;
      }
      grantedStart = grantedColon + 1;
      requiredStart = requiredColon + 1;
    }
  }

  private static boolean matchesSegment(
      String granted,
      int grantedStart,
      int grantedEnd,
      String required,
      int requiredStart,
      int requiredEnd) {
    int grantedSegLen = grantedEnd - grantedStart;
    if (grantedSegLen == 1 && granted.charAt(grantedStart) == '*') {
      return true;
    }
    int requiredSegLen = requiredEnd - requiredStart;
    return grantedSegLen == requiredSegLen
        && granted.regionMatches(grantedStart, required, requiredStart, grantedSegLen);
  }
}
