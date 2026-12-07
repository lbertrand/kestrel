package io.kestrel.aot.core;

import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;

import io.kestrel.aot.annotations.Bulkhead;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.TypeSpec;
import org.jspecify.annotations.Nullable;

/**
 * Validates {@link Bulkhead} annotations on {@code @Path} controllers and route methods, and emits
 * direct {@code io.kestrel.concurrency.Bulkhead} fields into {@code *_RouteProvider}.
 */
final class BulkheadCodegen {

  private static final ClassName RUNTIME_BULKHEAD =
      ClassName.get("io.kestrel.concurrency", "Bulkhead");

  private BulkheadCodegen() {}

  static Map<ExecutableElement, String> prepareBulkheads(
      TypeSpec.Builder typeBuilder,
      TypeElement controller,
      List<ExecutableElement> methods,
      ProcessingEnvironment env) {
    Map<ExecutableElement, String> fieldByMethod = new HashMap<>();
    Bulkhead classAnn = controller.getAnnotation(Bulkhead.class);
    @Nullable String classField = null;
    if (classAnn != null) {
      String defaultName = controller.getSimpleName().toString();
      classField =
          addBulkheadField(
              typeBuilder, "controllerBulkhead", classAnn, defaultName, controller, env);
    }

    int methodCounter = 0;
    for (ExecutableElement method : methods) {
      Bulkhead methodAnn = method.getAnnotation(Bulkhead.class);
      if (methodAnn != null) {
        String fieldName = "bulkhead_" + methodCounter++;
        String defaultName = controller.getSimpleName() + "." + method.getSimpleName();
        String added =
            addBulkheadField(typeBuilder, fieldName, methodAnn, defaultName, method, env);
        if (added != null) {
          fieldByMethod.put(method, added);
        }
      } else if (classField != null) {
        fieldByMethod.put(method, classField);
      }
    }
    return fieldByMethod;
  }

  private static @Nullable String addBulkheadField(
      TypeSpec.Builder typeBuilder,
      String fieldName,
      Bulkhead ann,
      String defaultName,
      Element target,
      ProcessingEnvironment env) {
    if (ann.maxConcurrent() < 1) {
      env.getMessager()
          .printMessage(
              Diagnostic.Kind.ERROR,
              "@Bulkhead maxConcurrent must be >= 1: " + ann.maxConcurrent(),
              target);
      return null;
    }
    Duration maxWait;
    try {
      maxWait = Duration.parse(ann.maxWait().trim());
    } catch (DateTimeParseException e) {
      env.getMessager()
          .printMessage(
              Diagnostic.Kind.ERROR,
              "@Bulkhead maxWait must be a valid ISO-8601 duration: " + ann.maxWait(),
              target);
      return null;
    }
    if (maxWait.isNegative()) {
      env.getMessager()
          .printMessage(
              Diagnostic.Kind.ERROR,
              "@Bulkhead maxWait must not be negative: " + ann.maxWait(),
              target);
      return null;
    }

    String effectiveName = ann.name().isBlank() ? defaultName : ann.name().trim();
    CodeBlock initializer =
        maxWait.isZero()
            ? CodeBlock.of("$T.of($S, $L)", RUNTIME_BULKHEAD, effectiveName, ann.maxConcurrent())
            : CodeBlock.of(
                "$T.of($S, $L, $T.ofNanos($LL))",
                RUNTIME_BULKHEAD,
                effectiveName,
                ann.maxConcurrent(),
                Duration.class,
                maxWait.toNanos());
    typeBuilder.addField(
        FieldSpec.builder(RUNTIME_BULKHEAD, fieldName, Modifier.PRIVATE, Modifier.FINAL)
            .initializer(initializer)
            .build());
    return fieldName;
  }
}
