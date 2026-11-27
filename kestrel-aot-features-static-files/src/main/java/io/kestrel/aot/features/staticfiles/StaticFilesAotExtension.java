package io.kestrel.aot.features.staticfiles;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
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
import io.kestrel.aot.staticfiles.StaticFiles;
import io.kestrel.aot.staticfiles.StaticFilesMappings;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import org.jspecify.annotations.Nullable;

/**
 * AOT extension that validates {@link StaticFiles} declarations on {@code @Kestrel} classes and
 * contributes direct {@code io.kestrel.staticfiles.StaticFiles} builder calls into the generated
 * application bootstrap.
 */
@AutoService(KestrelAotExtension.class)
public class StaticFilesAotExtension implements KestrelAotExtension {

  private static final ClassName STATIC_FILES =
      ClassName.get("io.kestrel.staticfiles", "StaticFiles");

  private @Nullable ProcessingEnvironment processingEnv;
  private final List<Mapping> mappings = new ArrayList<>();
  private final Set<String> analyzedTypes = new HashSet<>();
  private boolean hasErrors;

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
  }

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(StaticFiles.class.getName(), StaticFilesMappings.class.getName());
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    Set<TypeElement> candidates = new LinkedHashSet<>();
    collectCandidates(roundEnv.getElementsAnnotatedWith(StaticFiles.class), candidates);
    collectCandidates(roundEnv.getElementsAnnotatedWith(StaticFilesMappings.class), candidates);
    for (TypeElement typeElement : candidates) {
      if (analyzedTypes.add(typeElement.getQualifiedName().toString())) {
        analyzeType(typeElement);
      }
    }
  }

  private void collectCandidates(Set<? extends Element> elements, Set<TypeElement> candidates) {
    for (Element element : elements) {
      if (element instanceof TypeElement typeElement) {
        candidates.add(typeElement);
      }
    }
  }

  private void analyzeType(TypeElement typeElement) {
    if (typeElement.getAnnotation(Kestrel.class) == null) {
      reportError(
          "@StaticFiles must be declared on a class annotated with @Kestrel: "
              + typeElement.getQualifiedName(),
          typeElement);
      hasErrors = true;
      return;
    }
    for (StaticFiles ann : typeElement.getAnnotationsByType(StaticFiles.class)) {
      if (ann.location().isBlank()) {
        reportError("@StaticFiles location must not be blank", typeElement);
        hasErrors = true;
        continue;
      }
      if (ann.context().isBlank() || !ann.context().startsWith("/")) {
        reportError("@StaticFiles context must start with '/': " + ann.context(), typeElement);
        hasErrors = true;
        continue;
      }
      mappings.add(new Mapping(ann.location(), ann.context()));
    }
  }

  @Override
  public void generate() throws IOException {}

  @Override
  public List<CodeBlock> contributeToApplication(String builderVar) {
    if (mappings.isEmpty() || hasErrors) {
      return List.of();
    }
    Mapping first = mappings.getFirst();
    CodeBlock.Builder call =
        CodeBlock.builder()
            .add(
                "$L.feature($T.fromClasspath($S).at($S)",
                builderVar,
                STATIC_FILES,
                first.location(),
                first.context());
    for (int i = 1; i < mappings.size(); i++) {
      Mapping mapping = mappings.get(i);
      call.add(".and($S).at($S)", mapping.location(), mapping.context());
    }
    call.add(");\n");
    return List.of(call.build());
  }

  private void reportError(String message, Element element) {
    Objects.requireNonNull(processingEnv)
        .getMessager()
        .printMessage(Diagnostic.Kind.ERROR, message, element);
  }

  private record Mapping(String location, String context) {}
}
