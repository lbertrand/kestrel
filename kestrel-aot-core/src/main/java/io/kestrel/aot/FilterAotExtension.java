package io.kestrel.aot;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;
import javax.tools.Diagnostic;

import io.kestrel.aot.annotations.Filter;
import io.kestrel.aot.api.BeanWiringContext;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;

/**
 * AOT extension processing {@link Filter}-annotated {@code KestrelFilter} classes and emitting
 * ordered {@code builder.filter(...)} registrations into {@code *_AotApplication}.
 */
@AutoService(KestrelAotExtension.class)
public class FilterAotExtension implements KestrelAotExtension {

  private static final String KESTREL_FILTER = "io.kestrel.KestrelFilter";

  private @org.jspecify.annotations.Nullable ProcessingEnvironment processingEnv;
  private final Set<String> seenFilters = new HashSet<>();
  private final List<FilterDef> filters = new ArrayList<>();
  private boolean hasErrors;

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
  }

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(Filter.class.getName());
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    var env = java.util.Objects.requireNonNull(this.processingEnv);
    TypeElement filterInterface = env.getElementUtils().getTypeElement(KESTREL_FILTER);
    TypeMirror filterType = filterInterface != null ? filterInterface.asType() : null;
    for (Element element : roundEnv.getElementsAnnotatedWith(Filter.class)) {
      if (element instanceof TypeElement type
          && seenFilters.add(type.getQualifiedName().toString())) {
        analyzeFilter(type, filterType);
      }
    }
  }

  @Override
  public void generate() {}

  @Override
  public Set<TypeElement> requiredBeans() {
    if (hasErrors || filters.isEmpty()) {
      return Set.of();
    }
    Set<TypeElement> beans = new LinkedHashSet<>();
    for (FilterDef def : filters) {
      beans.add(def.type());
    }
    return beans;
  }

  @Override
  public List<CodeBlock> contributeToApplication(String builderVar, BeanWiringContext wiring) {
    if (hasErrors || filters.isEmpty()) {
      return List.of();
    }
    List<FilterDef> ordered =
        filters.stream()
            .sorted(
                Comparator.comparingInt(FilterDef::order)
                    .thenComparing(f -> f.type().getQualifiedName().toString()))
            .toList();

    List<CodeBlock> contributions = new ArrayList<>(ordered.size());
    for (FilterDef def : ordered) {
      CodeBlock instanceExpr =
          wiring != null
              ? CodeBlock.of("$L", wiring.resolve(def.type()))
              : CodeBlock.of("new $T()", ClassName.get(def.type()));
      if (def.path().isEmpty()) {
        contributions.add(CodeBlock.of("$L.filter($L);\n", builderVar, instanceExpr));
      } else {
        contributions.add(
            CodeBlock.of("$L.filter($S, $L);\n", builderVar, def.path(), instanceExpr));
      }
    }
    return contributions;
  }

  private void analyzeFilter(
      TypeElement type, @org.jspecify.annotations.Nullable TypeMirror filterType) {
    var env = java.util.Objects.requireNonNull(this.processingEnv);
    if (!BeanConstructorResolver.validateConcreteType(type, "@Filter", env)) {
      hasErrors = true;
      return;
    }
    if (filterType != null && !env.getTypeUtils().isAssignable(type.asType(), filterType)) {
      env.getMessager()
          .printMessage(
              Diagnostic.Kind.ERROR,
              "@Filter class must implement io.kestrel.KestrelFilter: " + type.getQualifiedName(),
              type);
      hasErrors = true;
      return;
    }
    Filter annotation = type.getAnnotation(Filter.class);
    String path = annotation.path();
    if (!path.isEmpty() && path.isBlank()) {
      env.getMessager()
          .printMessage(
              Diagnostic.Kind.ERROR,
              "@Filter(path) must not be blank when specified: " + type.getQualifiedName(),
              type);
      hasErrors = true;
      return;
    }
    filters.add(new FilterDef(type, path.trim(), annotation.order()));
  }

  private record FilterDef(TypeElement type, String path, int order) {}
}
