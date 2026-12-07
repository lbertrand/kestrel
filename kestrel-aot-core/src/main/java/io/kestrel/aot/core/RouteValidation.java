package io.kestrel.aot.core;

import java.lang.annotation.Annotation;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.tools.Diagnostic;

import io.kestrel.aot.annotations.Body;
import io.kestrel.aot.annotations.Delete;
import io.kestrel.aot.annotations.Get;
import io.kestrel.aot.annotations.Patch;
import io.kestrel.aot.annotations.Path;
import io.kestrel.aot.annotations.PathParam;
import io.kestrel.aot.annotations.Post;
import io.kestrel.aot.annotations.Put;

/**
 * Compile-time validator for HTTP route declarations: detects duplicate routes, conflicting verb
 * annotations, path parameter mismatches, and invalid {@link Body} parameter usage.
 */
final class RouteValidation {

  private static final Pattern PATH_PARAM_PATTERN = Pattern.compile("\\{([^}]+)\\}");
  private static final Pattern MULTI_SLASH_PATTERN = Pattern.compile("/+");
  private static final List<Class<? extends Annotation>> VERB_ANNOTATIONS =
      List.of(Get.class, Post.class, Put.class, Delete.class, Patch.class);

  private RouteValidation() {}

  record RouteMeta(String verb, String subPath) {}

  static boolean validateAllRoutes(
      List<Map.Entry<TypeElement, List<ExecutableElement>>> sortedEntries,
      ProcessingEnvironment env) {
    boolean hasErrors = false;
    Map<String, String> seenRoutes = new HashMap<>();
    for (var entry : sortedEntries) {
      TypeElement controller = entry.getKey();
      String basePath =
          Optional.ofNullable(controller.getAnnotation(Path.class)).map(Path::value).orElse("");
      for (ExecutableElement method : entry.getValue()) {
        if (validateRouteMethod(controller, basePath, method, seenRoutes, env)) {
          hasErrors = true;
        }
      }
    }
    return hasErrors;
  }

  private static boolean validateRouteMethod(
      TypeElement controller,
      String basePath,
      ExecutableElement method,
      Map<String, String> seenRoutes,
      ProcessingEnvironment env) {
    boolean hasErrors = false;
    if (countHttpVerbs(method) > 1) {
      hasErrors = true;
      error(
          env,
          method,
          "Route method '"
              + method.getSimpleName()
              + "' must not declare multiple HTTP verb annotations");
    }
    RouteMeta meta = resolveRouteMeta(method);
    String normalizedPath = normalizeRoutePath(basePath + meta.subPath());
    String routeKey = meta.verb().toUpperCase(Locale.ROOT) + " " + normalizedPath;
    String ownerDesc = controller.getSimpleName() + "#" + method.getSimpleName();
    String existing = seenRoutes.putIfAbsent(routeKey, ownerDesc);
    if (existing != null) {
      hasErrors = true;
      error(
          env, method, "Duplicate route '" + routeKey + "' (already declared by " + existing + ")");
    }
    if (validateBodyParameters(meta.verb(), method, env)) {
      hasErrors = true;
    }
    HttpPrimitivesCodegen.validateMethod(meta.verb(), method, env);
    return hasErrors;
  }

  private static int countHttpVerbs(ExecutableElement method) {
    int count = 0;
    for (Class<? extends Annotation> verb : VERB_ANNOTATIONS) {
      if (method.getAnnotation(verb) != null) {
        count++;
      }
    }
    return count;
  }

  static String normalizeRoutePath(String raw) {
    String normalized = PATH_PARAM_PATTERN.matcher(raw).replaceAll("{*}");
    normalized = MULTI_SLASH_PATTERN.matcher(normalized).replaceAll("/");
    if (!normalized.startsWith("/")) {
      normalized = "/" + normalized;
    }
    if (normalized.length() > 1 && normalized.endsWith("/")) {
      normalized = normalized.substring(0, normalized.length() - 1);
    }
    return normalized;
  }

  private static boolean validateBodyParameters(
      String verb, ExecutableElement method, ProcessingEnvironment env) {
    boolean hasErrors = false;
    int bodyCount = 0;
    for (VariableElement param : method.getParameters()) {
      if (param.getAnnotation(Body.class) == null) {
        continue;
      }
      bodyCount++;
      if ("get".equals(verb)) {
        hasErrors = true;
        error(
            env,
            param,
            "@Body is not supported on @Get handler '"
                + method.getSimpleName()
                + "' (HTTP GET requests should not carry a request body)");
      }
      if (bodyCount > 1) {
        hasErrors = true;
        error(
            env,
            param,
            "Route method '"
                + method.getSimpleName()
                + "' cannot declare multiple @Body parameters");
      }
    }
    return hasErrors;
  }

  static void validatePathParams(String path, ExecutableElement method, ProcessingEnvironment env) {
    Set<String> placeholders = new HashSet<>();
    Matcher m = PATH_PARAM_PATTERN.matcher(path);
    while (m.find()) {
      placeholders.add(m.group(1));
    }
    Set<String> annos =
        method.getParameters().stream()
            .filter(p -> p.getAnnotation(PathParam.class) != null)
            .map(p -> p.getAnnotation(PathParam.class).value())
            .collect(Collectors.toSet());
    if (!placeholders.equals(annos)) {
      error(env, method, "Path mismatch: " + placeholders + " vs " + annos);
    }
  }

  static RouteMeta resolveRouteMeta(ExecutableElement m) {
    if (m.getAnnotation(Post.class) != null) {
      return new RouteMeta("post", m.getAnnotation(Post.class).value());
    }
    if (m.getAnnotation(Put.class) != null) {
      return new RouteMeta("put", m.getAnnotation(Put.class).value());
    }
    if (m.getAnnotation(Delete.class) != null) {
      return new RouteMeta("delete", m.getAnnotation(Delete.class).value());
    }
    if (m.getAnnotation(Patch.class) != null) {
      return new RouteMeta("patch", m.getAnnotation(Patch.class).value());
    }
    Get g = m.getAnnotation(Get.class);
    return new RouteMeta("get", g != null ? g.value() : "/");
  }

  private static void error(
      ProcessingEnvironment env, javax.lang.model.element.Element element, String message) {
    env.getMessager().printMessage(Diagnostic.Kind.ERROR, message, element);
  }
}
