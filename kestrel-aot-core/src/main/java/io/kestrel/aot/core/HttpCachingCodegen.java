package io.kestrel.aot.core;

import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeKind;

import io.kestrel.aot.annotations.CacheControl;
import io.kestrel.aot.support.DurationSupport;
import io.kestrel.aot.support.ElementSupport;
import io.kestrel.aot.support.RouteMetadata;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import org.jspecify.annotations.Nullable;

/**
 * Compile-time helper validating {@link CacheControl} directives and emitting direct {@code
 * Cache-Control} headers inside generated {@code *_RouteProvider} classes.
 */
final class HttpCachingCodegen {

  static final ClassName HTTP_HEADER_NAMES = ClassName.get("io.kestrel.http", "HttpHeaderNames");
  private static final ClassName CACHE_CONTROL = ClassName.get("io.kestrel.http", "CacheControl");

  private HttpCachingCodegen() {}

  static @Nullable String resolveHeaderValue(TypeElement controller, ExecutableElement method) {
    CacheControl ann = method.getAnnotation(CacheControl.class);
    if (ann == null) {
      ann = controller.getAnnotation(CacheControl.class);
    }
    if (ann == null || ann.etag() || validateAndFormat(ann) != null) {
      return null;
    }
    String header = formatHeader(ann);
    return header.isEmpty() ? null : header;
  }

  static void emitCacheControlHeader(
      CodeBlock.Builder lambdaBody, @Nullable String headerValue, String resVar) {
    if (headerValue != null) {
      lambdaBody.addStatement(
          "$L.header($T.CACHE_CONTROL, $S)", resVar, HTTP_HEADER_NAMES, headerValue);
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
    RouteMetadata.RouteVerb rv = RouteMetadata.resolveVerb(method);
    if (rv == null) {
      return null;
    }
    return new RouteTarget(rv.httpMethod(), RouteMetadata.joinPaths(basePath, rv.subPath()));
  }

  static boolean needsConditionalFilter(ExecutableElement method, CacheControl effective) {
    if (effective.etag()) {
      return true;
    }
    return hasAnyDirective(effective)
        && method.getReturnType().getKind() == TypeKind.VOID
        && method.getParameters().stream()
            .anyMatch(p -> ElementSupport.isType(p.asType(), "io.kestrel.KestrelResponse"));
  }

  static @Nullable CodeBlock buildCacheControlExpr(CacheControl ann) {
    if (!hasAnyDirective(ann)) {
      return null;
    }
    CodeBlock.Builder b = CodeBlock.builder().add("$T.builder()", CACHE_CONTROL);
    if (ann.noStore()) {
      b.add(".noStore()");
    }
    if (ann.noCache()) {
      b.add(".noCache()");
    }
    if (ann.isPublic()) {
      b.add(".isPublic()");
    }
    if (!ann.maxAge().isBlank()) {
      Duration maxAge = Duration.parse(ann.maxAge().trim());
      b.add(".maxAge(").add(DurationSupport.toCodeBlock(maxAge)).add(")");
    }
    if (ann.mustRevalidate()) {
      b.add(".mustRevalidate()");
    }
    b.add(".build()");
    return b.build();
  }

  record RouteTarget(String verb, String fullPath) {}
}
