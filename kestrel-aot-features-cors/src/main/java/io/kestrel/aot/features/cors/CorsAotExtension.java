package io.kestrel.aot.features.cors;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;

import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.annotations.Kestrel;
import io.kestrel.aot.cors.Cors;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import org.jspecify.annotations.Nullable;

/**
 * AOT extension that validates {@link Cors} declarations on {@code @Kestrel} classes and
 * contributes direct {@code io.kestrel.cors.Cors} feature wiring into the generated application
 * bootstrap.
 */
@AutoService(KestrelAotExtension.class)
public class CorsAotExtension implements KestrelAotExtension {

  private static final ClassName CORS_CLASS = ClassName.get("io.kestrel.cors", "Cors");

  private @Nullable ProcessingEnvironment processingEnv;
  private final Set<String> analyzedTypes = new HashSet<>();
  private @Nullable CorsSpec spec;
  private boolean hasErrors;

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
  }

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(Cors.class.getName());
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    for (Element element : roundEnv.getElementsAnnotatedWith(Cors.class)) {
      if (element instanceof TypeElement typeElement
          && analyzedTypes.add(typeElement.getQualifiedName().toString())) {
        analyzeType(typeElement);
      }
    }
  }

  @Override
  public void generate() throws IOException {}

  @Override
  public List<CodeBlock> contributeToApplication(String builderVar) {
    if (spec == null || hasErrors) {
      return List.of();
    }
    if (spec.isPermissivePreset()) {
      return List.of(CodeBlock.of("$L.feature($T.permissive());\n", builderVar, CORS_CLASS));
    }
    CodeBlock.Builder call =
        CodeBlock.builder().add("$L.feature($T.allowOrigins(", builderVar, CORS_CLASS);
    appendStringArgs(call, spec.allowedOrigins());
    call.add(")");
    if (!spec.allowedMethods().isEmpty()) {
      call.add(".allowMethods(");
      appendStringArgs(call, spec.allowedMethods());
      call.add(")");
    }
    if (!spec.allowedHeaders().isEmpty()) {
      call.add(".allowHeaders(");
      appendStringArgs(call, spec.allowedHeaders());
      call.add(")");
    }
    if (!spec.exposedHeaders().isEmpty()) {
      call.add(".exposeHeaders(");
      appendStringArgs(call, spec.exposedHeaders());
      call.add(")");
    }
    if (spec.allowCredentials()) {
      call.add(".allowCredentials(true)");
    }
    if (spec.maxAgeSeconds() >= 0L) {
      call.add(".maxAge($T.ofSeconds($LL))", Duration.class, spec.maxAgeSeconds());
    }
    call.add(");\n");
    return List.of(call.build());
  }

  private void analyzeType(TypeElement typeElement) {
    if (typeElement.getAnnotation(Kestrel.class) == null) {
      reportError(
          "@Cors must be declared on a class annotated with @Kestrel: "
              + typeElement.getQualifiedName(),
          typeElement);
      hasErrors = true;
      return;
    }
    if (this.spec != null) {
      reportError("Duplicate @Cors declaration on " + typeElement.getQualifiedName(), typeElement);
      hasErrors = true;
      return;
    }

    Cors ann = typeElement.getAnnotation(Cors.class);
    List<String> origins = normalize("allowedOrigins", ann.allowedOrigins(), true, typeElement);
    List<String> methods = normalize("allowedMethods", ann.allowedMethods(), false, typeElement);
    List<String> headers = normalize("allowedHeaders", ann.allowedHeaders(), false, typeElement);
    List<String> exposed = normalize("exposedHeaders", ann.exposedHeaders(), false, typeElement);
    if (origins == null || methods == null || headers == null || exposed == null) {
      return;
    }
    if (ann.allowCredentials() && origins.contains("*")) {
      reportError(
          "@Cors allowCredentials = true cannot be combined with wildcard '*' allowedOrigins",
          typeElement);
      hasErrors = true;
      return;
    }
    if (ann.maxAgeSeconds() < -1L) {
      reportError("@Cors maxAgeSeconds must be >= -1: " + ann.maxAgeSeconds(), typeElement);
      hasErrors = true;
      return;
    }
    this.spec =
        new CorsSpec(
            origins, methods, headers, exposed, ann.allowCredentials(), ann.maxAgeSeconds());
  }

  private @Nullable List<String> normalize(
      String attrName, String[] rawValues, boolean requiredNonEmpty, TypeElement typeElement) {
    if (requiredNonEmpty && rawValues.length == 0) {
      reportError("@Cors " + attrName + " must not be empty", typeElement);
      hasErrors = true;
      return null;
    }
    List<String> result = new ArrayList<>(rawValues.length);
    for (String value : rawValues) {
      if (value == null || value.isBlank()) {
        reportError("@Cors " + attrName + " must not contain blank entries", typeElement);
        hasErrors = true;
        return null;
      }
      result.add(value.trim());
    }
    return List.copyOf(result);
  }

  private static void appendStringArgs(CodeBlock.Builder call, List<String> values) {
    for (int i = 0; i < values.size(); i++) {
      if (i > 0) {
        call.add(", ");
      }
      call.add("$S", values.get(i));
    }
  }

  private void reportError(String message, Element element) {
    Objects.requireNonNull(processingEnv)
        .getMessager()
        .printMessage(Diagnostic.Kind.ERROR, message, element);
  }

  private record CorsSpec(
      List<String> allowedOrigins,
      List<String> allowedMethods,
      List<String> allowedHeaders,
      List<String> exposedHeaders,
      boolean allowCredentials,
      long maxAgeSeconds) {

    boolean isPermissivePreset() {
      return allowedOrigins.equals(List.of("*"))
          && allowedMethods.isEmpty()
          && allowedHeaders.isEmpty()
          && exposedHeaders.isEmpty()
          && !allowCredentials
          && maxAgeSeconds < 0L;
    }
  }
}
