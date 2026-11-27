package io.kestrel.aot.features.validation;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;

import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.validation.Email;
import io.kestrel.aot.validation.Max;
import io.kestrel.aot.validation.Min;
import io.kestrel.aot.validation.NotBlank;
import io.kestrel.aot.validation.NotEmpty;
import io.kestrel.aot.validation.NotNull;
import io.kestrel.aot.validation.Pattern;
import io.kestrel.aot.validation.Positive;
import io.kestrel.aot.validation.PositiveOrZero;
import io.kestrel.aot.validation.Size;
import io.kestrel.aot.validation.Valid;

import com.google.auto.service.AutoService;
import org.jspecify.annotations.Nullable;

/**
 * AOT extension that discovers {@link Valid}-annotated types and constrained DTOs/records and
 * generates zero-reflection {@code *_Validator} implementations at compile time.
 */
@AutoService(KestrelAotExtension.class)
public class ValidationAotExtension implements KestrelAotExtension {

  private static final Set<String> SUPPORTED_ANNOTATIONS =
      Set.of(
          Valid.class.getName(),
          NotNull.class.getName(),
          NotBlank.class.getName(),
          NotEmpty.class.getName(),
          Size.class.getName(),
          Min.class.getName(),
          Max.class.getName(),
          Positive.class.getName(),
          PositiveOrZero.class.getName(),
          Pattern.class.getName(),
          Email.class.getName());

  private @Nullable ProcessingEnvironment processingEnv;
  private final Map<String, TypeElement> targets = new TreeMap<>();

  private ProcessingEnvironment requireEnv() {
    return Objects.requireNonNull(processingEnv, "ProcessingEnvironment not initialized");
  }

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
  }

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return SUPPORTED_ANNOTATIONS;
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    for (Element element : roundEnv.getElementsAnnotatedWith(Valid.class)) {
      collectValidElement(element);
    }
    for (String annoName : SUPPORTED_ANNOTATIONS) {
      if (Valid.class.getName().equals(annoName)) {
        continue;
      }
      TypeElement annoType = requireEnv().getElementUtils().getTypeElement(annoName);
      if (annoType == null) {
        continue;
      }
      for (Element element : roundEnv.getElementsAnnotatedWith(annoType)) {
        if ((element.getKind().isField() || "RECORD_COMPONENT".equals(element.getKind().name()))
            && element.getEnclosingElement() instanceof TypeElement owner) {
          registerTarget(owner);
        }
      }
    }
  }

  private void collectValidElement(Element element) {
    if (element instanceof TypeElement te) {
      registerTarget(te);
      return;
    }
    if (element.getEnclosingElement() instanceof TypeElement owner
        && (element.getKind().isField() || "RECORD_COMPONENT".equals(element.getKind().name()))) {
      registerTarget(owner);
      collectTypeMirror(element.asType());
      return;
    }
    if ("PARAMETER".equals(element.getKind().name())) {
      collectTypeMirror(element.asType());
    }
  }

  private void registerTarget(TypeElement typeElement) {
    String qn = typeElement.getQualifiedName().toString();
    if (!targets.containsKey(qn)) {
      targets.put(qn, typeElement);
      scanNestedValidMembers(typeElement);
    }
  }

  private void scanNestedValidMembers(TypeElement typeElement) {
    for (Element enclosed : typeElement.getEnclosedElements()) {
      if ((enclosed.getKind().isField() || "RECORD_COMPONENT".equals(enclosed.getKind().name()))
          && enclosed.getAnnotation(Valid.class) != null) {
        collectTypeMirror(enclosed.asType());
      }
    }
  }

  private void collectTypeMirror(TypeMirror type) {
    if (ConstraintCodegen.isCollectionType(type, requireEnv())) {
      TypeMirror elemType = ConstraintCodegen.extractSingleTypeArg(type);
      TypeElement elemEl =
          elemType != null ? ValidatorClassGenerator.asCustomDeclaredType(elemType) : null;
      if (elemEl != null) {
        registerTarget(elemEl);
      }
      return;
    }
    TypeElement custom = ValidatorClassGenerator.asCustomDeclaredType(type);
    if (custom != null) {
      registerTarget(custom);
    }
  }

  @Override
  public void generate() throws IOException {
    if (targets.isEmpty()) {
      return;
    }
    Map<String, TypeElement> snapshot = new LinkedHashMap<>(targets);
    Set<String> validTargetNames = snapshot.keySet();
    for (TypeElement target : snapshot.values()) {
      ValidatorClassGenerator.generate(target, requireEnv(), validTargetNames);
    }
  }
}
