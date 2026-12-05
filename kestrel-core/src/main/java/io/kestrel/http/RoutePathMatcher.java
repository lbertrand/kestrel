package io.kestrel.http;

import java.util.List;

/** Package-private route segment and path prefix matching helpers. */
final class RoutePathMatcher {

  private RoutePathMatcher() {}

  static String requireNonBlank(String value, String name) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(name + " must not be null or blank");
    }
    return value.trim();
  }

  static String normalizePrefix(String prefix) {
    String trimmed = requireNonBlank(prefix, "prefix");
    return trimmed.startsWith("/") ? trimmed : "/" + trimmed;
  }

  static boolean matchesPrefix(String prefix, String path) {
    if ("/".equals(prefix)) {
      return true;
    }
    if (!path.startsWith(prefix)) {
      return false;
    }
    return path.length() == prefix.length() || path.charAt(prefix.length()) == '/';
  }

  static List<String> splitSegments(String pathPattern) {
    String normalized = normalizePrefix(pathPattern);
    if ("/".equals(normalized)) {
      return List.of();
    }
    return List.of(normalized.substring(1).split("/", -1));
  }

  static boolean matchesSegments(List<String> patternSegments, String actualPath) {
    List<String> actual = splitSegments(actualPath);
    if (patternSegments.size() != actual.size()) {
      return false;
    }
    for (int i = 0; i < patternSegments.size(); i++) {
      String expected = patternSegments.get(i);
      boolean isParam = expected.startsWith("{") && expected.endsWith("}");
      if (!isParam && !expected.equals(actual.get(i))) {
        return false;
      }
    }
    return true;
  }
}
