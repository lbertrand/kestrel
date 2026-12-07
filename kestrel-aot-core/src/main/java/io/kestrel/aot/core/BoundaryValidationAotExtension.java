package io.kestrel.aot.core;

import java.util.HashSet;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;

import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.annotations.MediaMarker;
import io.kestrel.aot.annotations.PersistenceMarker;

import com.google.auto.service.AutoService;

/**
 * Compile-time guardrail preventing any type from combining a {@link PersistenceMarker} annotation
 * with a {@link MediaMarker} annotation.
 */
@AutoService(KestrelAotExtension.class)
public class BoundaryValidationAotExtension implements KestrelAotExtension {

  private @org.jspecify.annotations.Nullable ProcessingEnvironment processingEnv;
  private final Set<String> checkedTypes = new HashSet<>();
  private boolean hasErrors;

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
  }

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of();
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    for (Element root : roundEnv.getRootElements()) {
      if (root instanceof TypeElement typeElement) {
        checkTypeRecursively(typeElement);
      }
    }
  }

  @Override
  public void generate() {}

  @Override
  public boolean hasErrors() {
    return hasErrors;
  }

  private void checkTypeRecursively(TypeElement type) {
    String fqcn = type.getQualifiedName().toString();
    if (checkedTypes.add(fqcn)) {
      validateType(type);
    }
    for (Element enclosed : type.getEnclosedElements()) {
      if (enclosed instanceof TypeElement nested) {
        checkTypeRecursively(nested);
      }
    }
  }

  private void validateType(TypeElement type) {
    String mediaName = null;
    String persistenceName = null;
    for (AnnotationMirror mirror : type.getAnnotationMirrors()) {
      Element annotationElement = mirror.getAnnotationType().asElement();
      if (annotationElement.getAnnotation(MediaMarker.class) != null && mediaName == null) {
        mediaName = annotationElement.getSimpleName().toString();
      }
      if (annotationElement.getAnnotation(PersistenceMarker.class) != null
          && persistenceName == null) {
        persistenceName = annotationElement.getSimpleName().toString();
      }
    }
    if (mediaName != null && persistenceName != null) {
      hasErrors = true;
      java.util.Objects.requireNonNull(processingEnv)
          .getMessager()
          .printMessage(
              Diagnostic.Kind.ERROR,
              "Type '"
                  + type.getSimpleName()
                  + "' cannot combine persistence annotation @"
                  + persistenceName
                  + " with media annotation @"
                  + mediaName
                  + "; keep database records and API DTOs separate",
              type);
    }
  }
}
