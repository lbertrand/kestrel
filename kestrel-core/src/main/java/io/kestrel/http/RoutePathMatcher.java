package io.kestrel.http;

import java.util.List;
import java.util.Objects;

/** Public zero-allocation route segment and path-prefix matching helpers. */
public final class RoutePathMatcher {

  private RoutePathMatcher() {}

  /** Ensures {@code value} is non-null and non-blank, returning the trimmed string. */
  public static String requireNonBlank(String value, String name) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(name + " must not be null or blank");
    }
    return value.trim();
  }

  /**
   * Normalizes a path prefix by ensuring a leading {@code /} and stripping trailing {@code /*} and
   * {@code /} suffixes (preserving {@code "/"} itself).
   */
  public static String normalizePrefix(String prefix) {
    return normalizePrefix(prefix, "prefix");
  }

  /** Normalizes a path prefix using {@code parameterName} in blank validation error messages. */
  public static String normalizePrefix(String prefix, String parameterName) {
    String trimmed = requireNonBlank(prefix, parameterName);
    String normalized = trimmed.startsWith("/") ? trimmed : "/" + trimmed;
    if (normalized.endsWith("/*")) {
      normalized = normalized.substring(0, normalized.length() - 2);
    }
    while (normalized.length() > 1 && normalized.endsWith("/")) {
      normalized = normalized.substring(0, normalized.length() - 1);
    }
    return normalized.isEmpty() ? "/" : normalized;
  }

  /**
   * Returns whether {@code path} matches {@code prefix} on a segment boundary, handling trailing
   * {@code /} or {@code /*} suffixes on {@code prefix} without allocating.
   */
  public static boolean matchesPrefix(String prefix, String path) {
    Objects.requireNonNull(prefix, "prefix must not be null");
    Objects.requireNonNull(path, "path must not be null");
    int effectiveEnd = effectivePrefixEnd(prefix);
    if (effectiveEnd <= 1) {
      return prefix.startsWith("/");
    }
    if (path.length() < effectiveEnd || !path.regionMatches(0, prefix, 0, effectiveEnd)) {
      return false;
    }
    return path.length() == effectiveEnd || path.charAt(effectiveEnd) == '/';
  }

  /** Splits a route {@code pathPattern} into immutable path segments. */
  public static List<String> splitSegments(String pathPattern) {
    String normalized = normalizePrefix(pathPattern, "pathPattern");
    if ("/".equals(normalized)) {
      return List.of();
    }
    return List.of(normalized.substring(1).split("/", -1));
  }

  /**
   * Matches {@code actualPath} against pre-split {@code patternSegments} (supporting {@code
   * {param}} placeholders) without allocating intermediate lists or segment strings.
   */
  public static boolean matchesSegments(List<String> patternSegments, String actualPath) {
    Objects.requireNonNull(patternSegments, "patternSegments must not be null");
    Objects.requireNonNull(actualPath, "actualPath must not be null");
    int expectedCount = patternSegments.size();
    int pos = actualPath.startsWith("/") ? 1 : 0;
    int effectiveEnd = stripTrailingSlashes(actualPath, pos);
    if (pos >= effectiveEnd) {
      return expectedCount == 0;
    }
    int matched = 0;
    while (pos <= effectiveEnd) {
      int slash = actualPath.indexOf('/', pos);
      int segEnd = (slash < 0 || slash >= effectiveEnd) ? effectiveEnd : slash;
      if (matched >= expectedCount
          || !segmentMatches(patternSegments.get(matched), actualPath, pos, segEnd)) {
        return false;
      }
      matched++;
      if (segEnd == effectiveEnd) {
        break;
      }
      pos = segEnd + 1;
    }
    return matched == expectedCount;
  }

  private static boolean segmentMatches(String expected, String actualPath, int start, int end) {
    if (expected.startsWith("{") && expected.endsWith("}")) {
      return true;
    }
    int len = end - start;
    return len == expected.length() && actualPath.regionMatches(start, expected, 0, len);
  }

  private static int stripTrailingSlashes(String path, int minIndex) {
    int end = path.length();
    while (end > minIndex && path.charAt(end - 1) == '/') {
      end--;
    }
    return end;
  }

  private static int effectivePrefixEnd(String prefix) {
    int end = prefix.length();
    if (end >= 2 && prefix.charAt(end - 2) == '/' && prefix.charAt(end - 1) == '*') {
      end -= 2;
    }
    while (end > 1 && prefix.charAt(end - 1) == '/') {
      end--;
    }
    return end;
  }
}
