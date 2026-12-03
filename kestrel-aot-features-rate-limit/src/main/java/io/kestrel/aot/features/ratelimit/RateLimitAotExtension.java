package io.kestrel.aot.features.ratelimit;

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

import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.annotations.Delete;
import io.kestrel.aot.annotations.Get;
import io.kestrel.aot.annotations.Kestrel;
import io.kestrel.aot.annotations.Patch;
import io.kestrel.aot.annotations.Path;
import io.kestrel.aot.annotations.Post;
import io.kestrel.aot.annotations.Put;
import io.kestrel.aot.api.BeanWiringContext;
import io.kestrel.aot.ratelimit.RateLimit;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import org.jspecify.annotations.Nullable;

/**
 * Compile-time {@link KestrelAotExtension} validating {@link RateLimit} placement/attributes and
 * wiring {@code RateLimiter.exceptionMapper()} into {@code *_AotApplication}.
 */
@AutoService(KestrelAotExtension.class)
public class RateLimitAotExtension implements KestrelAotExtension {

  private static final ClassName RATE_LIMITER =
      ClassName.get("io.kestrel.ratelimit", "RateLimiter");

  private @Nullable ProcessingEnvironment processingEnv;
  private final Set<String> validatedElements = new HashSet<>();
  private boolean hasKestrelApp;
  private boolean rateLimitActive;
  private boolean hasErrors;

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
  }

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(RateLimit.class.getName(), Kestrel.class.getName());
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    for (Element el : roundEnv.getElementsAnnotatedWith(Kestrel.class)) {
      if (el.getKind() == ElementKind.CLASS) {
        hasKestrelApp = true;
      }
    }
    for (Element el : roundEnv.getElementsAnnotatedWith(RateLimit.class)) {
      rateLimitActive = true;
      validateTarget(el);
    }
  }

  @Override
  public void generate() {}

  @Override
  public List<CodeBlock> contributeToApplication(String builderVar, BeanWiringContext wiring) {
    if (!hasKestrelApp || !rateLimitActive || hasErrors) {
      return List.of();
    }
    return List.of(
        CodeBlock.of("$L.exceptionMapper($T.exceptionMapper());\n", builderVar, RATE_LIMITER));
  }

  private void validateTarget(Element el) {
    String key = el.getKind() + ":" + el;
    if (!validatedElements.add(key)) {
      return;
    }
    RateLimit ann = Objects.requireNonNull(el.getAnnotation(RateLimit.class));
    if (el instanceof TypeElement typeEl) {
      if (typeEl.getKind() != ElementKind.CLASS || typeEl.getAnnotation(Path.class) == null) {
        error(el, "@RateLimit on a type is only valid on @Path controller classes");
      }
      if (!RateLimitValidator.validateAndReport(ann, el, requireEnv())) {
        hasErrors = true;
      }
      return;
    }
    if (el instanceof ExecutableElement method) {
      validateMethodTarget(method, ann);
    }
  }

  private void validateMethodTarget(ExecutableElement method, RateLimit ann) {
    if (!(method.getEnclosingElement() instanceof TypeElement owner)
        || owner.getAnnotation(Path.class) == null
        || !hasRouteVerb(method)) {
      error(method, "@RateLimit on a method requires a route annotation inside a @Path class");
    }
    if (method.getModifiers().contains(Modifier.PRIVATE)
        || method.getModifiers().contains(Modifier.STATIC)) {
      error(method, "@RateLimit route method must not be private or static");
    }
    if (!RateLimitValidator.validateAndReport(ann, method, requireEnv())) {
      hasErrors = true;
    }
  }

  private static boolean hasRouteVerb(ExecutableElement method) {
    return method.getAnnotation(Get.class) != null
        || method.getAnnotation(Post.class) != null
        || method.getAnnotation(Put.class) != null
        || method.getAnnotation(Delete.class) != null
        || method.getAnnotation(Patch.class) != null;
  }

  private ProcessingEnvironment requireEnv() {
    return Objects.requireNonNull(processingEnv, "ProcessingEnvironment not initialized");
  }

  private void error(Element el, String message) {
    hasErrors = true;
    requireEnv().getMessager().printMessage(Diagnostic.Kind.ERROR, message, el);
  }
}
