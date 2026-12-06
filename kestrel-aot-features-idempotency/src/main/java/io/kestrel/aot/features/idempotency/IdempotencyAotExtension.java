package io.kestrel.aot.features.idempotency;

import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;

import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.annotations.Delete;
import io.kestrel.aot.annotations.Get;
import io.kestrel.aot.annotations.Kestrel;
import io.kestrel.aot.annotations.Multipart;
import io.kestrel.aot.annotations.Part;
import io.kestrel.aot.annotations.Patch;
import io.kestrel.aot.annotations.Path;
import io.kestrel.aot.annotations.Post;
import io.kestrel.aot.annotations.Put;
import io.kestrel.aot.idempotency.Idempotent;
import io.kestrel.aot.support.AbstractKestrelAotExtension;
import io.kestrel.aot.support.DurationSupport;
import io.kestrel.aot.support.ElementSupport;

import com.google.auto.service.AutoService;

/**
 * Compile-time {@link KestrelAotExtension} validating {@link Idempotent} route methods. Route
 * wrapper generation and optional {@code IdempotencyStore} wiring are handled by {@link
 * IdempotencyRouteGuardGenerator} so idempotency executes after security and rate-limiting.
 */
@AutoService(KestrelAotExtension.class)
public class IdempotencyAotExtension extends AbstractKestrelAotExtension {

  private final Set<String> analyzedMethods = new HashSet<>();

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(Idempotent.class.getName(), Kestrel.class.getName());
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    trackApplication(roundEnv);
    for (Element el : roundEnv.getElementsAnnotatedWith(Idempotent.class)) {
      if (el instanceof ExecutableElement method) {
        analyzeMethod(method);
      }
    }
  }

  @Override
  public void generate() {}

  private void analyzeMethod(ExecutableElement method) {
    if (!(method.getEnclosingElement() instanceof TypeElement owner)) {
      return;
    }
    String key = ElementSupport.methodSignatureKey(method, requireEnv().getTypeUtils());
    if (!analyzedMethods.add(key)) {
      return;
    }
    if (owner.getAnnotation(Path.class) == null) {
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
    if (!hasMutationRoute(method)) {
      error(method, "@Idempotent requires @Post, @Put, or @Patch route annotation");
      return;
    }
    if (isMultipartMethod(method)) {
      error(method, "@Idempotent is not supported on @Multipart routes");
      return;
    }
    Idempotent ann = Objects.requireNonNull(method.getAnnotation(Idempotent.class));
    validateAttributes(method, ann);
  }

  private void validateAttributes(ExecutableElement method, Idempotent ann) {
    try {
      DurationSupport.parsePositiveMillis(ann.ttl(), "@Idempotent ttl");
    } catch (IllegalArgumentException e) {
      error(method, e.getMessage() != null ? e.getMessage() : "Invalid @Idempotent ttl");
    }
    if (ann.header().isBlank()) {
      error(method, "@Idempotent header must not be blank");
    }
  }

  static boolean isMultipartMethod(ExecutableElement method) {
    if (method.getAnnotation(Multipart.class) != null) {
      return true;
    }
    return method.getParameters().stream().anyMatch(p -> p.getAnnotation(Part.class) != null);
  }

  private static boolean hasMutationRoute(ExecutableElement method) {
    return method.getAnnotation(Post.class) != null
        || method.getAnnotation(Put.class) != null
        || method.getAnnotation(Patch.class) != null;
  }
}
