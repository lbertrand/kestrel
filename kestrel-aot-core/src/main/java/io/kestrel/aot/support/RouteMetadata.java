package io.kestrel.aot.support;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;

import io.kestrel.aot.annotations.Delete;
import io.kestrel.aot.annotations.Get;
import io.kestrel.aot.annotations.Patch;
import io.kestrel.aot.annotations.Path;
import io.kestrel.aot.annotations.Post;
import io.kestrel.aot.annotations.Put;

import org.jspecify.annotations.Nullable;

/**
 * Shared HTTP route verb extraction, path normalization/joining, and {@code {param}} placeholder
 * helpers for AOT extensions.
 */
public final class RouteMetadata {

  private static final Pattern PARAM_PATTERN = Pattern.compile("\\{([^/}]+)}");

  private RouteMetadata() {}

  /** Resolved HTTP verb and sub-path from a route method annotation. */
  public record RouteVerb(String httpMethod, String subPath) {}

  /** Extracts the single HTTP verb and sub-path from {@code method}, or {@code null} if none. */
  public static @Nullable RouteVerb resolveVerb(ExecutableElement method) {
    Get get = method.getAnnotation(Get.class);
    if (get != null) {
      return new RouteVerb("GET", get.value());
    }
    Post post = method.getAnnotation(Post.class);
    if (post != null) {
      return new RouteVerb("POST", post.value());
    }
    Put put = method.getAnnotation(Put.class);
    if (put != null) {
      return new RouteVerb("PUT", put.value());
    }
    Delete delete = method.getAnnotation(Delete.class);
    if (delete != null) {
      return new RouteVerb("DELETE", delete.value());
    }
    Patch patch = method.getAnnotation(Patch.class);
    if (patch != null) {
      return new RouteVerb("PATCH", patch.value());
    }
    return null;
  }

  /** Normalizes a controller {@link Path} base path (leading {@code /}, no trailing {@code /}). */
  public static String normalizeBase(String raw) {
    String trimmed = raw == null ? "" : raw.trim();
    if (trimmed.isEmpty() || "/".equals(trimmed)) {
      return "";
    }
    String withSlash = trimmed.startsWith("/") ? trimmed : "/" + trimmed;
    while (withSlash.length() > 1 && withSlash.endsWith("/")) {
      withSlash = withSlash.substring(0, withSlash.length() - 1);
    }
    return "/".equals(withSlash) ? "" : withSlash;
  }

  /** Joins a controller base path and method sub-path into a canonical route path. */
  public static String joinPaths(String basePath, String subPath) {
    String base = normalizeBase(basePath);
    String sub = subPath == null ? "" : subPath.trim();
    if (sub.isEmpty() || "/".equals(sub)) {
      return base.isEmpty() ? "/" : base;
    }
    String subWithSlash = sub.startsWith("/") ? sub : "/" + sub;
    String joined = base + subWithSlash;
    while (joined.contains("//")) {
      joined = joined.replace("//", "/");
    }
    while (joined.length() > 1 && joined.endsWith("/")) {
      joined = joined.substring(0, joined.length() - 1);
    }
    return joined;
  }

  /** Resolves and joins the {@link Path} annotation on {@code controller} with {@code subPath}. */
  public static String normalizeFullPath(TypeElement controller, String subPath) {
    Path path = controller.getAnnotation(Path.class);
    String base = path != null ? path.value() : "";
    return joinPaths(base, subPath);
  }

  /** Extracts ordered {@code {param}} placeholder names from {@code routePath}. */
  public static Set<String> extractPathParams(String routePath) {
    Set<String> params = new LinkedHashSet<>();
    Matcher matcher = PARAM_PATTERN.matcher(routePath);
    while (matcher.find()) {
      params.add(matcher.group(1));
    }
    return Collections.unmodifiableSet(params);
  }
}
