package io.kestrel.aot;

import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;

import io.kestrel.aot.annotations.CacheControl;
import io.kestrel.aot.annotations.Delete;
import io.kestrel.aot.annotations.Get;
import io.kestrel.aot.annotations.Patch;
import io.kestrel.aot.annotations.Post;
import io.kestrel.aot.annotations.Put;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import org.jspecify.annotations.Nullable;

/**
 * Compile-time helper validating {@link CacheControl} directives and emitting direct {@code
 * Cache-Control} headers inside generated {@code *_RouteProvider} classes.
 */
final class HttpCachingCodegen {

  private static final ClassName HTTP_HEADER_NAMES =
      ClassName.get("io.kestrel.http", "HttpHeaderNames");

  private HttpCachingCodegen() {}

  static void emitCacheControlHeader(
      CodeBlock.Builder lambdaBody, TypeElement controller, ExecutableElement method) {
    CacheControl ann = method.getAnnotation(CacheControl.class);
    if (ann == null) {
      ann = controller.getAnnotation(CacheControl.class);
    }
    if (ann == null || ann.etag() || validateAndFormat(ann) != null) {
      return;
    }
    String header = formatHeader(ann);
    if (!header.isEmpty()) {
      lambdaBody.addStatement("res.header($T.CACHE_CONTROL, $S)", HTTP_HEADER_NAMES, header);
    }
  }

  static @Nullable String validateAndFormat(CacheControl ann) {
    if (ann.noStore() && (ann.isPublic() || !ann.maxAge().isBlank())) {
      return "@CacheControl noStore cannot be combined with isPublic or maxAge";
    }
    if (!ann.maxAge().isBlank()) {
      try {
        if (Duration.parse(ann.maxAge().trim()).isNegative()) {
          return "@CacheControl maxAge must not be negative";
        }
      } catch (DateTimeParseException ignored) {
        return "@CacheControl maxAge must be a valid ISO-8601 duration, got '" + ann.maxAge() + "'";
      }
    }
    if (!hasAnyDirective(ann) && !ann.etag()) {
      return "@CacheControl must specify at least one directive or etag = true";
    }
    return null;
  }

  static boolean hasAnyDirective(CacheControl ann) {
    return ann.isPublic()
        || ann.noStore()
        || ann.noCache()
        || ann.mustRevalidate()
        || !ann.maxAge().isBlank();
  }

  static String formatHeader(CacheControl ann) {
    List<String> parts = new ArrayList<>();
    if (ann.noStore()) {
      parts.add("no-store");
    }
    if (ann.noCache()) {
      parts.add("no-cache");
    }
    if (ann.isPublic()) {
      parts.add("public");
    }
    if (!ann.maxAge().isBlank()) {
      parts.add("max-age=" + Duration.parse(ann.maxAge().trim()).toSeconds());
    }
    if (ann.mustRevalidate()) {
      parts.add("must-revalidate");
    }
    return String.join(", ", parts);
  }

  static @Nullable RouteTarget resolveRouteTarget(String basePath, ExecutableElement method) {
    String normBase = normalizeBase(basePath);
    Get get = method.getAnnotation(Get.class);
    if (get != null) {
      return new RouteTarget("GET", joinPaths(normBase, get.value()));
    }
    Post post = method.getAnnotation(Post.class);
    if (post != null) {
      return new RouteTarget("POST", joinPaths(normBase, post.value()));
    }
    Put put = method.getAnnotation(Put.class);
    if (put != null) {
      return new RouteTarget("PUT", joinPaths(normBase, put.value()));
    }
    Delete delete = method.getAnnotation(Delete.class);
    if (delete != null) {
      return new RouteTarget("DELETE", joinPaths(normBase, delete.value()));
    }
    Patch patch = method.getAnnotation(Patch.class);
    if (patch != null) {
      return new RouteTarget("PATCH", joinPaths(normBase, patch.value()));
    }
    return null;
  }

  static String normalizeBase(String raw) {
    String trimmed = raw.trim();
    if (!trimmed.isEmpty() && !trimmed.startsWith("/")) {
      trimmed = "/" + trimmed;
    }
    while (trimmed.endsWith("/") && trimmed.length() > 1) {
      trimmed = trimmed.substring(0, trimmed.length() - 1);
    }
    return trimmed;
  }

  private static String joinPaths(String base, String sub) {
    String s = sub.trim();
    if (s.isEmpty() || "/".equals(s)) {
      return base.isEmpty() ? "/" : base;
    }
    if (!s.startsWith("/")) {
      s = "/" + s;
    }
    return "/".equals(base) ? s : base + s;
  }

  record RouteTarget(String verb, String fullPath) {}
}
