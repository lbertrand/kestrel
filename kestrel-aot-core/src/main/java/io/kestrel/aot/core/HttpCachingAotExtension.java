package io.kestrel.aot.core;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;

import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.annotations.CacheControl;
import io.kestrel.aot.annotations.Compress;
import io.kestrel.aot.annotations.Delete;
import io.kestrel.aot.annotations.Get;
import io.kestrel.aot.annotations.Kestrel;
import io.kestrel.aot.annotations.Patch;
import io.kestrel.aot.annotations.Path;
import io.kestrel.aot.annotations.Post;
import io.kestrel.aot.annotations.Put;
import io.kestrel.aot.annotations.Sse;
import io.kestrel.aot.api.BeanWiringContext;
import io.kestrel.aot.core.HttpCachingCodegen.RouteTarget;
import io.kestrel.aot.support.AbstractKestrelAotExtension;
import io.kestrel.aot.support.DurationSupport;
import io.kestrel.aot.support.ElementSupport;
import io.kestrel.aot.support.RouteMetadata;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import org.jspecify.annotations.Nullable;

/**
 * Compile-time {@link KestrelAotExtension} validating {@link Compress} and {@link CacheControl}
 * annotations and wiring non-stacking {@code CompressionFilter} / {@code ConditionalGetFilter} into
 * {@code *_AotApplication} using effective per-route precedence ({@code method > controller >
 * app}).
 */
@AutoService(KestrelAotExtension.class)
public class HttpCachingAotExtension extends AbstractKestrelAotExtension {

  private static final ClassName COMPRESSION_FILTER =
      ClassName.get("io.kestrel.http", "CompressionFilter");
  private static final ClassName CONDITIONAL_GET_FILTER =
      ClassName.get("io.kestrel.http", "ConditionalGetFilter");
  private static final ClassName CACHE_CONTROL = ClassName.get("io.kestrel.http", "CacheControl");

  private final Set<String> analyzedCompress = new HashSet<>();
  private final Set<String> analyzedCacheControl = new HashSet<>();
  private final Set<String> seenControllers = new HashSet<>();
  private final Map<TypeElement, List<ExecutableElement>> controllerRoutes = new HashMap<>();
  private final Map<TypeElement, Compress> controllerCompress = new HashMap<>();
  private final Map<ExecutableElement, Compress> methodCompress = new HashMap<>();
  private final Map<TypeElement, CacheControl> controllerCacheControl = new HashMap<>();
  private final Map<ExecutableElement, CacheControl> methodCacheControl = new HashMap<>();
  private @Nullable Compress appCompress;

  @Override
  public int order() {
    return -500;
  }

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(
        Compress.class.getName(),
        CacheControl.class.getName(),
        Kestrel.class.getName(),
        Path.class.getName(),
        Get.class.getName(),
        Post.class.getName(),
        Put.class.getName(),
        Delete.class.getName(),
        Patch.class.getName());
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    trackApplication(roundEnv);
    analyzeControllers(roundEnv);
    for (Element el : roundEnv.getElementsAnnotatedWith(Compress.class)) {
      analyzeCompressElement(el);
    }
    for (Element el : roundEnv.getElementsAnnotatedWith(CacheControl.class)) {
      analyzeCacheControlElement(el);
    }
  }

  private void analyzeControllers(RoundEnvironment roundEnv) {
    for (Element el : roundEnv.getElementsAnnotatedWith(Path.class)) {
      if (el instanceof TypeElement controller) {
        registerController(controller);
      }
    }
    for (var verbAnn : List.of(Get.class, Post.class, Put.class, Delete.class, Patch.class)) {
      for (Element el : roundEnv.getElementsAnnotatedWith(verbAnn)) {
        if (el instanceof ExecutableElement method
            && method.getEnclosingElement() instanceof TypeElement controller) {
          registerController(controller);
        }
      }
    }
  }

  private void registerController(TypeElement controller) {
    if (controller.getKind() != ElementKind.INTERFACE
        && seenControllers.add(controller.getQualifiedName().toString())) {
      collectControllerRoutes(controller);
    }
  }

  @Override
  public void generate() {}

  @Override
  public List<CodeBlock> contributeToApplication(String builderVar, BeanWiringContext wiring) {
    if (!hasApplication() || hasErrors()) {
      return List.of();
    }
    List<CodeBlock> blocks = new ArrayList<>();
    buildCompressionSpecs().stream()
        .sorted(
            Comparator.comparingInt(CompressSpec::scopeOrder).thenComparing(CompressSpec::sortKey))
        .forEach(spec -> blocks.add(emitCompressionFilter(builderVar, spec)));
    buildConditionalSpecs().stream()
        .sorted(
            Comparator.comparingInt(ConditionalSpec::scopeOrder)
                .thenComparing(ConditionalSpec::sortKey))
        .forEach(spec -> blocks.add(emitConditionalFilter(builderVar, spec)));
    return blocks;
  }

  private void collectControllerRoutes(TypeElement controller) {
    List<ExecutableElement> routes = new ArrayList<>();
    for (Element enclosed : controller.getEnclosedElements()) {
      if (enclosed instanceof ExecutableElement method
          && RouteMetadata.resolveVerb(method) != null) {
        routes.add(method);
      }
    }
    controllerRoutes.put(controller, routes);
  }

  private List<CompressSpec> buildCompressionSpecs() {
    List<CompressSpec> specs = new ArrayList<>();
    boolean hasOverrides = !controllerCompress.isEmpty() || !methodCompress.isEmpty();
    if (appCompress != null && !hasOverrides) {
      specs.add(new CompressSpec(0, "*", null, null, null, appCompress.minBytes()));
      return specs;
    }
    if (appCompress == null) {
      addControllerPrefixSpecs(specs);
    }
    for (Map.Entry<TypeElement, List<ExecutableElement>> entry : controllerRoutes.entrySet()) {
      addExpandedRouteCompressSpecs(specs, entry.getKey(), entry.getValue(), hasOverrides);
    }
    return specs;
  }

  private void addControllerPrefixSpecs(List<CompressSpec> specs) {
    for (Map.Entry<TypeElement, Compress> entry : controllerCompress.entrySet()) {
      TypeElement controller = entry.getKey();
      String base = controllerBasePath(controller);
      if (canUsePrefixFilter(controller, base, hasMethodOverride(controller, methodCompress))) {
        String prefix = RouteMetadata.normalizeBase(base);
        specs.add(new CompressSpec(1, prefix, null, null, prefix, entry.getValue().minBytes()));
      }
    }
  }

  private void addExpandedRouteCompressSpecs(
      List<CompressSpec> specs,
      TypeElement controller,
      List<ExecutableElement> routes,
      boolean hasOverrides) {
    Compress ctrlAnn = controllerCompress.get(controller);
    String base = controllerBasePath(controller);
    boolean usedPrefixFilter =
        appCompress == null
            && ctrlAnn != null
            && canUsePrefixFilter(controller, base, hasMethodOverride(controller, methodCompress));
    if (usedPrefixFilter) {
      return;
    }
    boolean expandRoutes = (appCompress != null && hasOverrides) || ctrlAnn != null;
    for (ExecutableElement method : routes) {
      if (method.getAnnotation(Sse.class) != null) {
        continue;
      }
      Compress effective = resolveEffectiveCompress(method, ctrlAnn, expandRoutes);
      if (effective != null) {
        RouteTarget target =
            Objects.requireNonNull(HttpCachingCodegen.resolveRouteTarget(base, method));
        specs.add(
            new CompressSpec(
                2,
                target.verb() + ":" + target.fullPath(),
                target.verb(),
                target.fullPath(),
                null,
                effective.minBytes()));
      }
    }
  }

  private @Nullable Compress resolveEffectiveCompress(
      ExecutableElement method, @Nullable Compress ctrlAnn, boolean expandRoutes) {
    Compress methodAnn = methodCompress.get(method);
    if (methodAnn != null) {
      return methodAnn;
    }
    if (!expandRoutes) {
      return null;
    }
    return ctrlAnn != null ? ctrlAnn : appCompress;
  }

  private List<ConditionalSpec> buildConditionalSpecs() {
    List<ConditionalSpec> specs = new ArrayList<>();
    for (Map.Entry<TypeElement, List<ExecutableElement>> entry : controllerRoutes.entrySet()) {
      TypeElement controller = entry.getKey();
      CacheControl ctrlAnn = controllerCacheControl.get(controller);
      boolean hasMethodOverrides = hasMethodOverride(controller, methodCacheControl);
      String base = controllerBasePath(controller);
      if (ctrlAnn != null
          && ctrlAnn.etag()
          && canUsePrefixFilter(controller, base, hasMethodOverrides)) {
        String prefix = RouteMetadata.normalizeBase(base);
        specs.add(new ConditionalSpec(1, prefix, null, null, prefix, ctrlAnn));
        continue;
      }
      for (ExecutableElement method : entry.getValue()) {
        if (method.getAnnotation(Sse.class) != null) {
          continue;
        }
        CacheControl effective = methodCacheControl.getOrDefault(method, ctrlAnn);
        if (effective != null && effective.etag()) {
          RouteTarget target =
              Objects.requireNonNull(HttpCachingCodegen.resolveRouteTarget(base, method));
          specs.add(
              new ConditionalSpec(
                  2,
                  target.verb() + ":" + target.fullPath(),
                  target.verb(),
                  target.fullPath(),
                  null,
                  effective));
        }
      }
    }
    return specs;
  }

  private static String controllerBasePath(TypeElement controller) {
    Path pathAnn = controller.getAnnotation(Path.class);
    return pathAnn != null ? pathAnn.value() : "";
  }

  private boolean canUsePrefixFilter(
      TypeElement controller, String base, boolean hasMethodOverride) {
    if (hasMethodOverride || controller.getAnnotation(Path.class) == null) {
      return false;
    }
    String prefix = RouteMetadata.normalizeBase(base);
    return !prefix.isEmpty() && prefix.indexOf('{') < 0 && !hasSseRoute(controller);
  }

  private boolean hasSseRoute(TypeElement controller) {
    for (ExecutableElement method : controllerRoutes.getOrDefault(controller, List.of())) {
      if (method.getAnnotation(Sse.class) != null) {
        return true;
      }
    }
    return false;
  }

  private boolean hasMethodOverride(TypeElement controller, Map<ExecutableElement, ?> overrides) {
    for (ExecutableElement method : controllerRoutes.getOrDefault(controller, List.of())) {
      if (overrides.containsKey(method)) {
        return true;
      }
    }
    return false;
  }

  private void analyzeCompressElement(Element el) {
    if (el instanceof TypeElement typeEl
        && analyzedCompress.add("T:" + typeEl.getQualifiedName())) {
      Compress ann = Objects.requireNonNull(typeEl.getAnnotation(Compress.class));
      if (ann.minBytes() < 0) {
        error(typeEl, "@Compress minBytes must be >= 0");
        return;
      }
      if (typeEl.getAnnotation(Kestrel.class) != null) {
        appCompress = ann;
        return;
      }
      if (typeEl.getAnnotation(Path.class) != null) {
        controllerCompress.put(typeEl, ann);
        return;
      }
      error(typeEl, "@Compress on a class requires @Kestrel or @Path");
      return;
    }
    String key =
        el instanceof ExecutableElement method
            ? ElementSupport.methodSignatureKey(method, requireEnv().getTypeUtils())
            : "";
    if (el instanceof ExecutableElement method && analyzedCompress.add(key)) {
      analyzeCompressMethod(method);
    }
  }

  private void analyzeCompressMethod(ExecutableElement method) {
    if (!(method.getEnclosingElement() instanceof TypeElement owner)) {
      return;
    }
    Path path = owner.getAnnotation(Path.class);
    if (path == null) {
      error(method, "@Compress method must be declared inside a @Path controller");
      return;
    }
    if (isPrivateOrStatic(method)) {
      error(method, "@Compress route method must not be private or static");
      return;
    }
    if (method.getAnnotation(Sse.class) != null) {
      error(method, "@Compress is not supported on @Sse streaming routes");
      return;
    }
    RouteTarget target = HttpCachingCodegen.resolveRouteTarget(path.value(), method);
    if (target == null) {
      error(method, "@Compress requires an HTTP route annotation (@Get, @Post, etc.)");
      return;
    }
    Compress ann = Objects.requireNonNull(method.getAnnotation(Compress.class));
    if (ann.minBytes() < 0) {
      error(method, "@Compress minBytes must be >= 0");
      return;
    }
    methodCompress.put(method, ann);
  }

  private void analyzeCacheControlElement(Element el) {
    if (el instanceof TypeElement typeEl
        && analyzedCacheControl.add("T:" + typeEl.getQualifiedName())) {
      Path path = typeEl.getAnnotation(Path.class);
      if (path == null) {
        error(typeEl, "@CacheControl on a class requires @Path");
        return;
      }
      CacheControl ann = Objects.requireNonNull(typeEl.getAnnotation(CacheControl.class));
      String validationError = HttpCachingCodegen.validateAndFormat(ann);
      if (validationError != null) {
        error(typeEl, validationError);
        return;
      }
      controllerCacheControl.put(typeEl, ann);
      return;
    }
    String key =
        el instanceof ExecutableElement method
            ? ElementSupport.methodSignatureKey(method, requireEnv().getTypeUtils())
            : "";
    if (el instanceof ExecutableElement method && analyzedCacheControl.add(key)) {
      analyzeCacheControlMethod(method);
    }
  }

  private void analyzeCacheControlMethod(ExecutableElement method) {
    if (!(method.getEnclosingElement() instanceof TypeElement owner)) {
      return;
    }
    Path path = owner.getAnnotation(Path.class);
    if (path == null) {
      error(method, "@CacheControl method must be declared inside a @Path controller");
      return;
    }
    if (isPrivateOrStatic(method)) {
      error(method, "@CacheControl route method must not be private or static");
      return;
    }
    RouteTarget target = HttpCachingCodegen.resolveRouteTarget(path.value(), method);
    if (target == null) {
      error(method, "@CacheControl requires an HTTP route annotation (@Get, @Post, etc.)");
      return;
    }
    CacheControl ann = Objects.requireNonNull(method.getAnnotation(CacheControl.class));
    String validationError = HttpCachingCodegen.validateAndFormat(ann);
    if (validationError != null) {
      error(method, validationError);
      return;
    }
    if (ann.etag() && method.getAnnotation(Sse.class) != null) {
      error(method, "@CacheControl(etag = true) is not supported on @Sse routes");
      return;
    }
    methodCacheControl.put(method, ann);
  }

  private static CodeBlock emitCompressionFilter(String builderVar, CompressSpec spec) {
    if (spec.method() != null && spec.path() != null) {
      return CodeBlock.of(
          "$L.filter($T.builder().forRoute($S, $S).minResponseBytes($L).build());\n",
          builderVar,
          COMPRESSION_FILTER,
          spec.method(),
          spec.path(),
          spec.minBytes());
    }
    if (spec.prefix() != null) {
      return CodeBlock.of(
          "$L.filter($T.builder().forPathPrefix($S).minResponseBytes($L).build());\n",
          builderVar,
          COMPRESSION_FILTER,
          spec.prefix(),
          spec.minBytes());
    }
    return CodeBlock.of(
        "$L.filter($T.builder().minResponseBytes($L).build());\n",
        builderVar,
        COMPRESSION_FILTER,
        spec.minBytes());
  }

  private static CodeBlock emitConditionalFilter(String builderVar, ConditionalSpec spec) {
    CodeBlock.Builder b =
        CodeBlock.builder()
            .add("$L.filter($T.builder().etag(true)", builderVar, CONDITIONAL_GET_FILTER);
    if (spec.method() != null && spec.path() != null) {
      b.add(".forRoute($S, $S)", spec.method(), spec.path());
    } else if (spec.prefix() != null) {
      b.add(".forPathPrefix($S)", spec.prefix());
    }
    CodeBlock ccExpr = buildCacheControlExpr(spec.ann());
    if (ccExpr != null) {
      b.add(".cacheControl(").add(ccExpr).add(")");
    }
    b.add(".build());\n");
    return b.build();
  }

  private static @Nullable CodeBlock buildCacheControlExpr(CacheControl ann) {
    if (!HttpCachingCodegen.hasAnyDirective(ann)) {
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

  private static boolean isPrivateOrStatic(ExecutableElement method) {
    return method.getModifiers().contains(Modifier.PRIVATE)
        || method.getModifiers().contains(Modifier.STATIC);
  }

  private record CompressSpec(
      int scopeOrder,
      String sortKey,
      @Nullable String method,
      @Nullable String path,
      @Nullable String prefix,
      int minBytes) {}

  private record ConditionalSpec(
      int scopeOrder,
      String sortKey,
      @Nullable String method,
      @Nullable String path,
      @Nullable String prefix,
      CacheControl ann) {}
}
