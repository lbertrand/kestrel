package io.kestrel.aot;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;

import io.kestrel.aot.HttpCachingCodegen.RouteTarget;
import io.kestrel.aot.annotations.CacheControl;
import io.kestrel.aot.annotations.Compress;
import io.kestrel.aot.annotations.Kestrel;
import io.kestrel.aot.annotations.Path;
import io.kestrel.aot.annotations.Sse;
import io.kestrel.aot.api.BeanWiringContext;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import org.jspecify.annotations.Nullable;

/**
 * Compile-time {@link KestrelAotExtension} validating {@link Compress} and {@link CacheControl}
 * annotations and wiring {@code CompressionFilter} / {@code ConditionalGetFilter} into {@code
 * *_AotApplication}.
 */
@AutoService(KestrelAotExtension.class)
public class HttpCachingAotExtension implements KestrelAotExtension {

  private static final ClassName COMPRESSION_FILTER =
      ClassName.get("io.kestrel.http", "CompressionFilter");
  private static final ClassName CONDITIONAL_GET_FILTER =
      ClassName.get("io.kestrel.http", "ConditionalGetFilter");
  private static final ClassName CACHE_CONTROL = ClassName.get("io.kestrel.http", "CacheControl");
  private static final ClassName DURATION = ClassName.get(Duration.class);

  private @Nullable ProcessingEnvironment processingEnv;
  private final Set<String> analyzedCompress = new HashSet<>();
  private final Set<String> analyzedCacheControl = new HashSet<>();
  private final List<CompressSpec> compressSpecs = new ArrayList<>();
  private final List<ConditionalSpec> conditionalSpecs = new ArrayList<>();
  private boolean hasKestrelApp;
  private boolean hasErrors;

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
  }

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(Compress.class.getName(), CacheControl.class.getName(), Kestrel.class.getName());
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    for (Element el : roundEnv.getElementsAnnotatedWith(Kestrel.class)) {
      if (el.getKind() == ElementKind.CLASS) {
        hasKestrelApp = true;
      }
    }
    for (Element el : roundEnv.getElementsAnnotatedWith(Compress.class)) {
      analyzeCompressElement(el);
    }
    for (Element el : roundEnv.getElementsAnnotatedWith(CacheControl.class)) {
      analyzeCacheControlElement(el);
    }
  }

  @Override
  public void generate() {}

  @Override
  public List<CodeBlock> contributeToApplication(String builderVar, BeanWiringContext wiring) {
    if (!hasKestrelApp || hasErrors || (compressSpecs.isEmpty() && conditionalSpecs.isEmpty())) {
      return List.of();
    }
    List<CodeBlock> blocks = new ArrayList<>();
    compressSpecs.stream()
        .sorted(
            Comparator.comparingInt(CompressSpec::scopeOrder).thenComparing(CompressSpec::sortKey))
        .forEach(spec -> blocks.add(emitCompressionFilter(builderVar, spec)));
    conditionalSpecs.stream()
        .sorted(
            Comparator.comparingInt(ConditionalSpec::scopeOrder)
                .thenComparing(ConditionalSpec::sortKey))
        .forEach(spec -> blocks.add(emitConditionalFilter(builderVar, spec)));
    return blocks;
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
        compressSpecs.add(new CompressSpec(0, "*", null, null, null, ann.minBytes()));
        return;
      }
      Path path = typeEl.getAnnotation(Path.class);
      if (path != null) {
        String prefix = HttpCachingCodegen.normalizeBase(path.value());
        compressSpecs.add(new CompressSpec(1, prefix, null, null, prefix, ann.minBytes()));
        return;
      }
      error(typeEl, "@Compress on a class requires @Kestrel or @Path");
      return;
    }
    if (el instanceof ExecutableElement method && analyzedCompress.add(methodKey(method))) {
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
    compressSpecs.add(
        new CompressSpec(
            2,
            target.verb() + ":" + target.fullPath(),
            target.verb(),
            target.fullPath(),
            null,
            ann.minBytes()));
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
      if (ann.etag()) {
        String prefix = HttpCachingCodegen.normalizeBase(path.value());
        conditionalSpecs.add(new ConditionalSpec(1, prefix, null, null, prefix, ann));
      }
      return;
    }
    if (el instanceof ExecutableElement method && analyzedCacheControl.add(methodKey(method))) {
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
    if (ann.etag()) {
      conditionalSpecs.add(
          new ConditionalSpec(
              2,
              target.verb() + ":" + target.fullPath(),
              target.verb(),
              target.fullPath(),
              null,
              ann));
    }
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
      b.add(".maxAge($T.parse($S))", DURATION, ann.maxAge().trim());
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

  private static String methodKey(ExecutableElement method) {
    return method.getEnclosingElement() + "#" + method.getSimpleName();
  }

  private ProcessingEnvironment requireEnv() {
    return Objects.requireNonNull(processingEnv, "ProcessingEnvironment not initialized");
  }

  private void error(Element el, String message) {
    hasErrors = true;
    requireEnv().getMessager().printMessage(Diagnostic.Kind.ERROR, message, el);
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
