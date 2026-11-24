package io.kestrel.aot.features.jdbc;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;

import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.jdbc.Column;
import io.kestrel.aot.jdbc.RowMapped;

import com.google.auto.service.AutoService;

/**
 * AOT extension that discovers {@link RowMapped} records and generates zero-reflection {@code
 * *_RowMapper} implementations at compile time.
 */
@AutoService(KestrelAotExtension.class)
public class RowMapperAotExtension implements KestrelAotExtension {

  private ProcessingEnvironment processingEnv;
  private final Map<String, TypeElement> targets = new LinkedHashMap<>();
  private boolean hasErrors;

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
  }

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(RowMapped.class.getName(), Column.class.getName());
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    for (Element element : roundEnv.getElementsAnnotatedWith(RowMapped.class)) {
      if (!(element instanceof TypeElement typeElement) || !isAccessibleRecord(typeElement)) {
        reportError(
            "@RowMapped is only supported on public records: " + element.getSimpleName(), element);
        hasErrors = true;
        continue;
      }
      if (validateRecordComponents(typeElement)) {
        targets.putIfAbsent(typeElement.getQualifiedName().toString(), typeElement);
      }
    }
    for (Element element : roundEnv.getElementsAnnotatedWith(Column.class)) {
      Column column = element.getAnnotation(Column.class);
      if (column != null && column.value().isBlank()) {
        reportError("@Column value must not be blank", element);
        hasErrors = true;
      }
    }
  }

  @Override
  public void generate() throws IOException {
    if (targets.isEmpty() || hasErrors) {
      return;
    }
    for (TypeElement target : targets.values()) {
      RowMapperClassGenerator.generate(target, processingEnv);
    }
  }

  private boolean validateRecordComponents(TypeElement recordType) {
    for (RecordComponentElement component : recordType.getRecordComponents()) {
      Column column = component.getAnnotation(Column.class);
      if (column != null && column.value().isBlank()) {
        reportError("@Column value must not be blank", component);
        hasErrors = true;
        return false;
      }
      if (!RowMapperClassGenerator.isSupportedComponent(component, processingEnv)) {
        hasErrors = true;
        return false;
      }
    }
    return true;
  }

  private static boolean isAccessibleRecord(TypeElement typeElement) {
    if (typeElement.getKind() != ElementKind.RECORD) {
      return false;
    }
    Element current = typeElement;
    while (current != null && !(current instanceof PackageElement)) {
      if (!current.getModifiers().contains(Modifier.PUBLIC)) {
        return false;
      }
      if (current instanceof TypeElement te
          && te.getNestingKind().isNested()
          && !te.getModifiers().contains(Modifier.STATIC)) {
        return false;
      }
      current = current.getEnclosingElement();
    }
    return true;
  }

  private void reportError(String message, Element element) {
    processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, message, element);
  }
}
