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
      if (!isValidSegmentPair(
          granted, grantedStart, grantedEnd, required, requiredStart, requiredEnd)) {
        return false;
      }
      if (grantedColon < 0) {
        return isTailMatch(granted, grantedStart, grantedEnd, requiredColon >= 0);
      }
      if (requiredColon < 0) {
        return false;
      }
      grantedStart = grantedColon + 1;
      requiredStart = requiredColon + 1;
    }
  }

  private static boolean isValidSegmentPair(
      String granted,
      int grantedStart,
      int grantedEnd,
      String required,
      int requiredStart,
      int requiredEnd) {
    if (grantedEnd == grantedStart || requiredEnd == requiredStart) {
      return false;
    }
    return matchesSegment(granted, grantedStart, grantedEnd, required, requiredStart, requiredEnd);
  }

  private static boolean isTailMatch(
      String granted, int grantedStart, int grantedEnd, boolean requiredHasMore) {
    return isWildcard(granted, grantedStart, grantedEnd) || !requiredHasMore;
  }

  private static boolean isWildcard(String value, int start, int end) {
    return end - start == 1 && value.charAt(start) == '*';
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
