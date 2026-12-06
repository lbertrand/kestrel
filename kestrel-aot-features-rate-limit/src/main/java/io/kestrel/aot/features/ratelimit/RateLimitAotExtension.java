package io.kestrel.aot.features.ratelimit;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;

import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.annotations.Kestrel;
import io.kestrel.aot.annotations.Path;
import io.kestrel.aot.api.BeanWiringContext;
import io.kestrel.aot.ratelimit.RateLimit;
import io.kestrel.aot.support.AbstractKestrelAotExtension;
import io.kestrel.aot.support.ElementSupport;
import io.kestrel.aot.support.RouteMetadata;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;

/**
 * Compile-time {@link KestrelAotExtension} validating {@link RateLimit} placement/attributes and
 * wiring {@code RateLimiter.exceptionMapper()} into {@code *_AotApplication}.
 */
@AutoService(KestrelAotExtension.class)
public class RateLimitAotExtension extends AbstractKestrelAotExtension {

  private static final ClassName RATE_LIMITER =
      ClassName.get("io.kestrel.ratelimit", "RateLimiter");

  private final Set<String> validatedElements = new HashSet<>();
  private boolean rateLimitActive;

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(RateLimit.class.getName(), Kestrel.class.getName());
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    trackApplication(roundEnv);
    for (Element el : roundEnv.getElementsAnnotatedWith(RateLimit.class)) {
      rateLimitActive = true;
      validateTarget(el);
    }
  }

  @Override
  public void generate() {}

  @Override
  public List<CodeBlock> contributeToApplication(String builderVar, BeanWiringContext wiring) {
    if (!hasApplication() || !rateLimitActive || hasErrors()) {
      return List.of();
    }
    return List.of(
        CodeBlock.of("$L.exceptionMapper($T.exceptionMapper());\n", builderVar, RATE_LIMITER));
  }

  private void validateTarget(Element el) {
    if (el instanceof TypeElement typeEl) {
      if (!validatedElements.add("TYPE:" + typeEl.getQualifiedName())) {
        return;
      }
      RateLimit ann = Objects.requireNonNull(typeEl.getAnnotation(RateLimit.class));
      if (typeEl.getKind() != javax.lang.model.element.ElementKind.CLASS
          || typeEl.getAnnotation(Path.class) == null) {
        error(el, "@RateLimit on a type is only valid on @Path controller classes");
      }
      if (!RateLimitValidator.validateAndReport(ann, el, requireEnv())) {
        markError();
      }
      return;
    }
    if (el instanceof ExecutableElement method) {
      if (!validatedElements.add(
          ElementSupport.methodSignatureKey(method, requireEnv().getTypeUtils()))) {
        return;
      }
      RateLimit ann = Objects.requireNonNull(method.getAnnotation(RateLimit.class));
      validateMethodTarget(method, ann);
    }
  }

  private void validateMethodTarget(ExecutableElement method, RateLimit ann) {
    if (!(method.getEnclosingElement() instanceof TypeElement owner)
        || owner.getAnnotation(Path.class) == null
        || RouteMetadata.resolveVerb(method) == null) {
      error(method, "@RateLimit on a method requires a route annotation inside a @Path class");
    }
    if (method.getModifiers().contains(Modifier.PRIVATE)
        || method.getModifiers().contains(Modifier.STATIC)) {
      error(method, "@RateLimit route method must not be private or static");
    }
    if (!RateLimitValidator.validateAndReport(ann, method, requireEnv())) {
      markError();
    }
  }
}
