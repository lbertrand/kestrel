package io.kestrel.websocket;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/** Validates WebSocket path templates and extracts {@code {param}} segments from request paths. */
final class WebSocketPathTemplate {

  private static final Pattern PARAM_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

  private final String pattern;
  private final String normalizedKey;
  private final List<Segment> segments;

  private WebSocketPathTemplate(String pattern, String normalizedKey, List<Segment> segments) {
    this.pattern = pattern;
    this.normalizedKey = normalizedKey;
    this.segments = segments;
  }

  static WebSocketPathTemplate parse(String rawPattern) {
    Objects.requireNonNull(rawPattern, "path must not be null");
    String trimmed = rawPattern.trim();
    if (trimmed.isEmpty() || !trimmed.startsWith("/")) {
      throw new IllegalArgumentException("WebSocket path must start with '/': " + rawPattern);
    }
    if (trimmed.length() > 1 && trimmed.endsWith("/")) {
      trimmed = trimmed.substring(0, trimmed.length() - 1);
    }
    String[] rawSegments = trimmed.substring(1).split("/", -1);
    List<Segment> parsed = new ArrayList<>(rawSegments.length);
    List<String> keyParts = new ArrayList<>(rawSegments.length);
    Set<String> seenParams = new HashSet<>();
    for (String part : rawSegments) {
      if (trimmed.equals("/")) {
        break;
      }
      Segment segment = parseSegment(part, rawPattern, seenParams);
      parsed.add(segment);
      keyParts.add(segment.isParam() ? "{*}" : segment.literalOrName());
    }
    String key = parsed.isEmpty() ? "/" : "/" + String.join("/", keyParts);
    return new WebSocketPathTemplate(trimmed, key, List.copyOf(parsed));
  }

  private static Segment parseSegment(String part, String fullPath, Set<String> seenParams) {
    if (part.isEmpty()) {
      throw new IllegalArgumentException(
          "WebSocket path must not have empty segments: " + fullPath);
    }
    if (part.startsWith("{") && part.endsWith("}")) {
      String name = part.substring(1, part.length() - 1);
      if (!PARAM_NAME.matcher(name).matches()) {
        throw new IllegalArgumentException("Invalid WebSocket path parameter: " + part);
      }
      if (!seenParams.add(name)) {
        throw new IllegalArgumentException("Duplicate WebSocket path parameter: " + name);
      }
      return new Segment(true, name);
    }
    if (part.contains("{") || part.contains("}")) {
      throw new IllegalArgumentException("Malformed WebSocket path segment: " + part);
    }
    return new Segment(false, part);
  }

  String pattern() {
    return pattern;
  }

  String normalizedKey() {
    return normalizedKey;
  }

  Map<String, String> extract(String requestPath) {
    if (segments.isEmpty() || requestPath == null || !requestPath.startsWith("/")) {
      return Map.of();
    }
    String clean =
        requestPath.length() > 1 && requestPath.endsWith("/")
            ? requestPath.substring(0, requestPath.length() - 1)
            : requestPath;
    String[] actual = clean.substring(1).split("/", -1);
    if (actual.length != segments.size()) {
      return Map.of();
    }
    Map<String, String> params = new LinkedHashMap<>();
    for (int i = 0; i < segments.size(); i++) {
      Segment seg = segments.get(i);
      if (seg.isParam()) {
        params.put(seg.literalOrName(), actual[i]);
      }
    }
    return Map.copyOf(params);
  }

  private record Segment(boolean isParam, String literalOrName) {}
}
