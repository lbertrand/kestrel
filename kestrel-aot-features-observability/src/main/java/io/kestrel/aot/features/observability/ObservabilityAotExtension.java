package io.kestrel.aot.features.observability;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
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
import javax.lang.model.type.TypeMirror;
import javax.tools.Diagnostic;

import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.annotations.Kestrel;
import io.kestrel.aot.api.BeanWiringContext;
import io.kestrel.aot.observability.HealthCheck;
import io.kestrel.aot.observability.Observe;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import org.jspecify.annotations.Nullable;

/**
 * AOT extension that validates {@link Observe} and {@link HealthCheck} declarations and contributes
 * direct {@code io.kestrel.observability.Observability} feature wiring into the generated
 * application bootstrap.
 */
@AutoService(KestrelAotExtension.class)
public class ObservabilityAotExtension implements KestrelAotExtension {

  private static final ClassName OBSERVABILITY_CLASS =
      ClassName.get("io.kestrel.observability", "Observability");
  private static final ClassName HEALTH_CHECK_TYPE_CLASS =
      ClassName.get("io.kestrel.observability", "HealthCheckType");
  private static final ClassName KESTREL_LOGGING_CLASS =
      ClassName.get("io.kestrel.logging", "KestrelLogging");
  private static final ClassName ACCESS_LOG_FILTER_CLASS =
      ClassName.get("io.kestrel.logging", "AccessLogFilter");
  private static final String RUNTIME_HEALTH_CHECK = "io.kestrel.observability.HealthCheck";

  private @Nullable ProcessingEnvironment processingEnv;
  private final Set<String> analyzedObserveTypes = new HashSet<>();
  private final Set<String> analyzedHealthCheckTypes = new HashSet<>();
  private final Set<String> healthCheckNames = new HashSet<>();
  private final List<HealthCheckSpec> healthChecks = new ArrayList<>();
  private @Nullable ObserveSpec observeSpec;
  private @Nullable TypeElement observeElement;
  private boolean hasErrors;

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
  }

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(Observe.class.getName(), HealthCheck.class.getName());
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    for (Element element : roundEnv.getElementsAnnotatedWith(Observe.class)) {
      if (element instanceof TypeElement typeElement
          && analyzedObserveTypes.add(typeElement.getQualifiedName().toString())) {
        analyzeObserve(typeElement);
      }
    }
    for (Element element : roundEnv.getElementsAnnotatedWith(HealthCheck.class)) {
      if (element instanceof TypeElement typeElement
          && analyzedHealthCheckTypes.add(typeElement.getQualifiedName().toString())) {
        analyzeHealthCheck(typeElement);
      }
    }
  }

  @Override
  public void generate() throws IOException {
    if (observeSpec != null && !observeSpec.health() && !healthChecks.isEmpty()) {
      reportError(
          "@HealthCheck cannot be used when @Observe(health = false) disables health endpoints",
          Objects.requireNonNull(observeElement));
      hasErrors = true;
    }
  }

  @Override
  public Set<TypeElement> requiredBeans() {
    if (hasErrors || healthChecks.isEmpty()) {
      return Set.of();
    }
    Set<TypeElement> required = new LinkedHashSet<>();
    for (HealthCheckSpec check : healthChecks) {
      required.add(check.typeElement());
    }
    return required;
  }

  @Override
  public List<CodeBlock> contributeToApplication(String builderVar) {
    return contributeToApplication(builderVar, null);
  }

  @Override
  public List<CodeBlock> contributeToApplication(
      String builderVar, @Nullable BeanWiringContext wiring) {
    if (hasErrors || (observeSpec == null && healthChecks.isEmpty())) {
      return List.of();
    }
    ObserveSpec effective = observeSpec != null ? observeSpec : ObserveSpec.DEFAULTS;
    List<CodeBlock> statements = new ArrayList<>();
    if (effective.jsonLogging()) {
      statements.add(CodeBlock.of("$T.enableJson();\n", KESTREL_LOGGING_CLASS));
    }
    if (effective.accessLog()) {
      statements.add(
          CodeBlock.of("$L.filter($T.defaults());\n", builderVar, ACCESS_LOG_FILTER_CLASS));
    }
    CodeBlock.Builder call =
        CodeBlock.builder().add("$L.feature($T.defaults()", builderVar, OBSERVABILITY_CLASS);
    appendObserveOptions(call, effective);
    List<HealthCheckSpec> sorted =
        healthChecks.stream().sorted(Comparator.comparing(HealthCheckSpec::name)).toList();
    for (HealthCheckSpec check : sorted) {
      CodeBlock instanceExpr =
          wiring != null
              ? wiring.resolve(check.typeElement())
              : CodeBlock.of("new $T()", ClassName.get(check.typeElement()));
      call.add(
              ".healthCheck($S, $T.$L, ",
              check.name(),
              HEALTH_CHECK_TYPE_CLASS,
              check.type().name())
          .add(instanceExpr)
          .add(")");
    }
    call.add(");\n");
    statements.add(call.build());
    return List.copyOf(statements);
  }

  private static void appendObserveOptions(CodeBlock.Builder call, ObserveSpec spec) {
    if (!"/observe".equals(spec.endpoint())) {
      call.add(".endpoint($S)", spec.endpoint());
    }
    if (!spec.health()) {
      call.add(".health(false)");
    }
    if (!spec.healthDetails()) {
      call.add(".healthDetails(false)");
    }
    if (spec.systemHealthChecks()) {
      call.add(".systemHealthChecks(true)");
    }
    if (!spec.metrics()) {
      call.add(".metrics(false)");
    }
    if (!spec.tracing()) {
      call.add(".tracing(false)");
    }
  }

  private void analyzeObserve(TypeElement typeElement) {
    if (typeElement.getAnnotation(Kestrel.class) == null) {
      reportError(
          "@Observe must be declared on a class annotated with @Kestrel: "
              + typeElement.getQualifiedName(),
          typeElement);
      hasErrors = true;
      return;
    }
    if (this.observeSpec != null) {
      reportError(
          "Duplicate @Observe declaration on " + typeElement.getQualifiedName(), typeElement);
      hasErrors = true;
      return;
    }
    Observe ann = typeElement.getAnnotation(Observe.class);
    String endpoint = ann.endpoint().trim();
    if (endpoint.isEmpty() || !endpoint.startsWith("/")) {
      reportError(
          "@Observe endpoint must be non-blank and start with '/': " + endpoint, typeElement);
      hasErrors = true;
      return;
    }
    this.observeElement = typeElement;
    this.observeSpec =
        new ObserveSpec(
            endpoint,
            ann.health(),
            ann.healthDetails(),
            ann.systemHealthChecks(),
            ann.metrics(),
            ann.tracing(),
            ann.jsonLogging(),
            ann.accessLog());
  }

  private void analyzeHealthCheck(TypeElement typeElement) {
    if (!validateHealthCheckType(typeElement)) {
      hasErrors = true;
      return;
    }
    HealthCheck ann = typeElement.getAnnotation(HealthCheck.class);
    String name = ann.name().trim();
    if (name.isEmpty()) {
      reportError("@HealthCheck name must not be blank", typeElement);
      hasErrors = true;
      return;
    }
    if (!healthCheckNames.add(name)) {
      reportError("Duplicate @HealthCheck name '" + name + "'", typeElement);
      hasErrors = true;
      return;
    }
    healthChecks.add(new HealthCheckSpec(name, ann.type(), typeElement));
  }

  private boolean validateHealthCheckType(TypeElement typeElement) {
    if (typeElement.getKind() != ElementKind.CLASS
        || typeElement.getModifiers().contains(Modifier.ABSTRACT)
        || typeElement.getModifiers().contains(Modifier.PRIVATE)) {
      reportError(
          "@HealthCheck must annotate a concrete non-private class: "
              + typeElement.getQualifiedName(),
          typeElement);
      return false;
    }
    if (typeElement.getNestingKind().isNested()
        && !typeElement.getModifiers().contains(Modifier.STATIC)) {
      reportError(
          "@HealthCheck nested class must be static: " + typeElement.getQualifiedName(),
          typeElement);
      return false;
    }
    TypeElement contract =
        Objects.requireNonNull(processingEnv)
            .getElementUtils()
            .getTypeElement(RUNTIME_HEALTH_CHECK);
    TypeMirror typeMirror = typeElement.asType();
    if (contract == null
        || !Objects.requireNonNull(processingEnv)
            .getTypeUtils()
            .isAssignable(typeMirror, contract.asType())) {
      reportError(
          "@HealthCheck class must implement "
              + RUNTIME_HEALTH_CHECK
              + ": "
              + typeElement.getQualifiedName(),
          typeElement);
      return false;
    }
    if (!hasAccessibleConstructor(typeElement)) {
      reportError(
          "@HealthCheck class must have an accessible constructor: "
              + typeElement.getQualifiedName(),
          typeElement);
      return false;
    }
    return true;
  }

  private static boolean hasAccessibleConstructor(TypeElement typeElement) {
    for (Element enclosed : typeElement.getEnclosedElements()) {
      if (enclosed.getKind() == ElementKind.CONSTRUCTOR
          && enclosed instanceof ExecutableElement ctor
          && !ctor.getModifiers().contains(Modifier.PRIVATE)) {
        return true;
      }
    }
    return false;
  }

  private void reportError(String message, Element element) {
    Objects.requireNonNull(processingEnv)
        .getMessager()
        .printMessage(Diagnostic.Kind.ERROR, message, element);
  }

  private record ObserveSpec(
      String endpoint,
      boolean health,
      boolean healthDetails,
      boolean systemHealthChecks,
      boolean metrics,
      boolean tracing,
      boolean jsonLogging,
      boolean accessLog) {
    static final ObserveSpec DEFAULTS =
        new ObserveSpec("/observe", true, true, false, true, true, false, false);
  }

  private record HealthCheckSpec(String name, HealthCheck.Type type, TypeElement typeElement) {}
}
