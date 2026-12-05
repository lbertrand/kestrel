package io.kestrel.aot.features.idempotency;

import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;

import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.annotations.Delete;
import io.kestrel.aot.annotations.Get;
import io.kestrel.aot.annotations.Kestrel;
import io.kestrel.aot.annotations.Patch;
import io.kestrel.aot.annotations.Path;
import io.kestrel.aot.annotations.Post;
import io.kestrel.aot.annotations.Put;
import io.kestrel.aot.api.BeanWiringContext;
import io.kestrel.aot.idempotency.Idempotent;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import org.jspecify.annotations.Nullable;

/**
 * Compile-time {@link KestrelAotExtension} validating {@link Idempotent} route methods and wiring
 * route-scoped {@code IdempotencyFilter} instances directly into {@code *_AotApplication}.
 */
@AutoService(KestrelAotExtension.class)
public class IdempotencyAotExtension implements KestrelAotExtension {

  private static final String STORE_FQN = "io.kestrel.idempotency.IdempotencyStore";
  private static final ClassName IN_MEMORY_STORE =
      ClassName.get("io.kestrel.idempotency", "InMemoryIdempotencyStore");
  private static final ClassName IDEMPOTENCY_FILTER =
      ClassName.get("io.kestrel.idempotency", "IdempotencyFilter");
  private static final ClassName DURATION = ClassName.get(Duration.class);

  private @Nullable ProcessingEnvironment processingEnv;
  private final Set<String> analyzedMethods = new HashSet<>();
  private final List<IdempotentSpec> specs = new ArrayList<>();
  private boolean hasKestrelApp;
  private boolean hasErrors;

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
  }

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(Idempotent.class.getName(), Kestrel.class.getName());
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    for (Element el : roundEnv.getElementsAnnotatedWith(Kestrel.class)) {
      if (el.getKind() == ElementKind.CLASS) {
        hasKestrelApp = true;
      }
    }
    for (Element el : roundEnv.getElementsAnnotatedWith(Idempotent.class)) {
      if (el instanceof ExecutableElement method) {
        analyzeMethod(method);
      }
    }
  }

  @Override
  public void generate() {}

  @Override
  public List<CodeBlock> contributeToApplication(String builderVar, BeanWiringContext wiring) {
    if (!hasKestrelApp || specs.isEmpty() || hasErrors) {
      return List.of();
    }
    List<CodeBlock> contributions = new ArrayList<>();
    TypeElement storeType = requireEnv().getElementUtils().getTypeElement(STORE_FQN);
    Optional<CodeBlock> wiredStore =
        storeType != null ? wiring.resolveOptional(storeType) : Optional.empty();
    CodeBlock storeExpr;
    if (wiredStore.isPresent()) {
      storeExpr = wiredStore.get();
    } else {
      contributions.add(
          CodeBlock.of("var kestrelIdempotencyStore = $T.builder().build();\n", IN_MEMORY_STORE));
      storeExpr = CodeBlock.of("kestrelIdempotencyStore");
    }

    List<IdempotentSpec> sorted =
        specs.stream()
            .sorted(
                Comparator.comparing(IdempotentSpec::method).thenComparing(IdempotentSpec::path))
            .toList();
    for (IdempotentSpec spec : sorted) {
      contributions.add(
          CodeBlock.of(
              "$L.filter($T.builder($L).forRoute($S, $S).ttl($T.parse($S)).required($L).headerName($S).build());\n",
              builderVar,
              IDEMPOTENCY_FILTER,
              storeExpr,
              spec.method(),
              spec.path(),
              DURATION,
              spec.ttl(),
              spec.required(),
              spec.header()));
    }
    return contributions;
  }

  private void analyzeMethod(ExecutableElement method) {
    if (!(method.getEnclosingElement() instanceof TypeElement owner)) {
      return;
    }
    String key = owner.getQualifiedName() + "#" + method.getSimpleName();
    if (!analyzedMethods.add(key)) {
      return;
    }
    Path controllerPath = owner.getAnnotation(Path.class);
    if (controllerPath == null) {
      error(method, "@Idempotent method must be declared inside a @Path controller class");
      return;
    }
    if (method.getModifiers().contains(Modifier.PRIVATE)
        || method.getModifiers().contains(Modifier.STATIC)) {
      error(method, "@Idempotent route method must not be private or static");
      return;
    }
    if (method.getAnnotation(Get.class) != null || method.getAnnotation(Delete.class) != null) {
      error(method, "@Idempotent is not allowed on @Get or @Delete routes");
      return;
    }
    RouteTarget target = resolveMutationRoute(method);
    if (target == null) {
      error(method, "@Idempotent requires @Post, @Put, or @Patch route annotation");
      return;
    }
    Idempotent ann = Objects.requireNonNull(method.getAnnotation(Idempotent.class));
    if (!validateAttributes(method, ann)) {
      return;
    }
    String fullPath = normalizeFullPath(controllerPath.value(), target.subPath());
    specs.add(
        new IdempotentSpec(
            target.httpMethod(), fullPath, ann.ttl().trim(), ann.required(), ann.header().trim()));
  }

  private boolean validateAttributes(ExecutableElement method, Idempotent ann) {
    boolean ok = true;
    String ttlRaw = ann.ttl().trim();
    if (!isPositiveDuration(ttlRaw)) {
      error(
          method,
          "@Idempotent ttl must be a positive ISO-8601 duration (>= 1ms), got '" + ann.ttl() + "'");
      ok = false;
    }
    if (ann.header().isBlank()) {
      error(method, "@Idempotent header must not be blank");
      ok = false;
    }
    return ok;
  }

  private static @Nullable RouteTarget resolveMutationRoute(ExecutableElement method) {
    Post post = method.getAnnotation(Post.class);
    if (post != null) {
      return new RouteTarget("POST", post.value());
    }
    Put put = method.getAnnotation(Put.class);
    if (put != null) {
      return new RouteTarget("PUT", put.value());
    }
    Patch patch = method.getAnnotation(Patch.class);
    if (patch != null) {
      return new RouteTarget("PATCH", patch.value());
    }
    return null;
  }

  private static String normalizeFullPath(String basePath, String subPath) {
    String base = basePath.trim();
    if (!base.isEmpty() && !base.startsWith("/")) {
      base = "/" + base;
    }
    while (base.endsWith("/") && base.length() > 1) {
      base = base.substring(0, base.length() - 1);
    }
    String sub = subPath.trim();
    if (sub.isEmpty() || "/".equals(sub)) {
      return base.isEmpty() ? "/" : base;
    }
    if (!sub.startsWith("/")) {
      sub = "/" + sub;
    }
    return "/".equals(base) ? sub : base + sub;
  }

  private static boolean isPositiveDuration(String raw) {
    if (raw.isEmpty()) {
      return false;
    }
    try {
      Duration d = Duration.parse(raw);
      return !d.isZero() && !d.isNegative() && d.toMillis() >= 1L;
    } catch (DateTimeParseException ignored) {
      return false;
    }
  }

  private ProcessingEnvironment requireEnv() {
    return Objects.requireNonNull(processingEnv, "ProcessingEnvironment not initialized");
  }

  private void error(Element el, String message) {
    hasErrors = true;
    requireEnv().getMessager().printMessage(Diagnostic.Kind.ERROR, message, el);
  }

  private record RouteTarget(String httpMethod, String subPath) {}

  private record IdempotentSpec(
      String method, String path, String ttl, boolean required, String header) {}
}
