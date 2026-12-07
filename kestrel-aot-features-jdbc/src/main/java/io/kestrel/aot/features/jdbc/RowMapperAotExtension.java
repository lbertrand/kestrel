package io.kestrel.aot.features.jdbc;

import java.io.IOException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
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
import io.kestrel.jdbc.SqlIdentifiers;

import com.google.auto.service.AutoService;
import org.jspecify.annotations.Nullable;

/**
 * AOT extension that discovers {@link RowMapped} records and generates zero-reflection {@code
 * *_RowMapper} implementations at compile time.
 */
@AutoService(KestrelAotExtension.class)
public class RowMapperAotExtension implements KestrelAotExtension {

  private @Nullable ProcessingEnvironment processingEnv;

  private ProcessingEnvironment requireEnv() {
    return Objects.requireNonNull(processingEnv, "ProcessingEnvironment not initialized");
  }

  private final Map<String, TypeElement> pendingTargets = new LinkedHashMap<>();
  private final Set<String> generatedMappers = new HashSet<>();
  private final Set<String> checkedRowMapperTypes = new HashSet<>();
  private boolean hasErrors;

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
  }

  @Override
  public boolean hasErrors() {
    return hasErrors;
  }

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(RowMapped.class.getName(), Column.class.getName());
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    if (!JdbcBoundaryValidator.validateRowMapperDeclarations(
        roundEnv, checkedRowMapperTypes, requireEnv())) {
      hasErrors = true;
    }
    analyzeRowMapped(roundEnv);
    validateColumnAnnotations(roundEnv);
  }

  private void analyzeRowMapped(RoundEnvironment roundEnv) {
    for (Element element : roundEnv.getElementsAnnotatedWith(RowMapped.class)) {
      if (!(element instanceof TypeElement typeElement) || !isAccessibleRecord(typeElement)) {
        reportError(
            "@RowMapped is only supported on public records: " + element.getSimpleName(), element);
        hasErrors = true;
        continue;
      }
      if (JdbcBoundaryValidator.hasMediaMarker(typeElement)) {
        hasErrors = true;
        continue;
      }
      String fqcn = typeElement.getQualifiedName().toString();
      if (!generatedMappers.contains(fqcn)
          && !pendingTargets.containsKey(fqcn)
          && validateRecordComponents(typeElement)) {
        pendingTargets.put(fqcn, typeElement);
      }
    }
  }

  private void validateColumnAnnotations(RoundEnvironment roundEnv) {
    for (Element element : roundEnv.getElementsAnnotatedWith(Column.class)) {
      Column column = element.getAnnotation(Column.class);
      if (column != null && !SqlIdentifiers.isValidIdentifier(column.value())) {
        reportError(
            "@Column value must be a valid SQL identifier: '" + column.value() + "'", element);
        hasErrors = true;
      }
    }
  }

  @Override
  public void generateInitial() throws IOException {
    if (pendingTargets.isEmpty() || hasErrors) {
      return;
    }
    for (Map.Entry<String, TypeElement> entry : pendingTargets.entrySet()) {
      if (generatedMappers.add(entry.getKey())) {
        RowMapperClassGenerator.generate(entry.getValue(), requireEnv());
      }
    }
    pendingTargets.clear();
  }

  @Override
  public void generate() {}

  private boolean validateRecordComponents(TypeElement recordType) {
    for (RecordComponentElement component : recordType.getRecordComponents()) {
      Column column = component.getAnnotation(Column.class);
      if (column != null && !SqlIdentifiers.isValidIdentifier(column.value())) {
        hasErrors = true;
        return false;
      }
      if (!RowMapperClassGenerator.isSupportedComponent(component, requireEnv())) {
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
    requireEnv().getMessager().printMessage(Diagnostic.Kind.ERROR, message, element);
  }
}
