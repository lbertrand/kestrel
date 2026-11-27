package io.kestrel.aot.features.validation;

import java.io.IOException;
import java.lang.annotation.Annotation;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeMirror;
import javax.tools.Diagnostic;

import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.annotations.Body;
import io.kestrel.aot.annotations.Delete;
import io.kestrel.aot.annotations.Get;
import io.kestrel.aot.annotations.Patch;
import io.kestrel.aot.annotations.Post;
import io.kestrel.aot.annotations.Put;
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

  private static final String GUARDRAILS_OPTION = "kestrel.guardrails";

  private static final Set<String> CONSTRAINT_ANNOTATIONS =
      Set.of(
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

  private static final Set<String> SUPPORTED_ANNOTATIONS =
      Set.of(
          Valid.class.getName(),
          Body.class.getName(),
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
  private final Set<String> checkedBodyParams = new HashSet<>();
  private Diagnostic.Kind guardrailSeverity = Diagnostic.Kind.ERROR;
  private boolean guardrailsEnabled = true;

  private ProcessingEnvironment requireEnv() {
    return Objects.requireNonNull(processingEnv, "ProcessingEnvironment not initialized");
  }

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
    String mode = processingEnv.getOptions().getOrDefault(GUARDRAILS_OPTION, "strict").trim();
    if ("off".equalsIgnoreCase(mode)) {
      this.guardrailsEnabled = false;
      this.guardrailSeverity = Diagnostic.Kind.NOTE;
    } else if ("warn".equalsIgnoreCase(mode)) {
      this.guardrailsEnabled = true;
      this.guardrailSeverity = Diagnostic.Kind.WARNING;
    } else {
      this.guardrailsEnabled = true;
      this.guardrailSeverity = Diagnostic.Kind.ERROR;
    }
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
    for (String annoName : CONSTRAINT_ANNOTATIONS) {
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
    validateBodyParameters(roundEnv);
  }

  private void validateBodyParameters(RoundEnvironment roundEnv) {
    if (!guardrailsEnabled) {
      return;
    }
    for (Element element : roundEnv.getElementsAnnotatedWith(Body.class)) {
      if (element instanceof VariableElement param
          && param.getAnnotation(Valid.class) == null
          && param.getEnclosingElement() instanceof ExecutableElement method
          && isHttpRouteMethod(method)
          && method.getEnclosingElement() instanceof TypeElement owner
          && owner.getKind() != ElementKind.INTERFACE) {
        String key =
            owner.getQualifiedName() + "#" + method.getSimpleName() + ":" + param.getSimpleName();
        if (checkedBodyParams.add(key)) {
          checkBodyParamConstraints(param);
        }
      }
    }
  }

  private void checkBodyParamConstraints(VariableElement param) {
    TypeElement target = ValidatorClassGenerator.asCustomDeclaredType(param.asType());
    if (target != null && hasValidationConstraints(target, new HashSet<>())) {
      requireEnv()
          .getMessager()
          .printMessage(
              guardrailSeverity,
              "Parameter '"
                  + param.getSimpleName()
                  + "' has constrained type '"
                  + target.getSimpleName()
                  + "' but is missing @Valid; add @Valid to enforce validation at runtime",
              param);
    }
  }

  private static final List<Class<? extends Annotation>> ROUTE_VERBS =
      List.of(Get.class, Post.class, Put.class, Delete.class, Patch.class);

  private static boolean isHttpRouteMethod(ExecutableElement method) {
    for (Class<? extends Annotation> verb : ROUTE_VERBS) {
      if (method.getAnnotation(verb) != null) {
        return true;
      }
    }
    return false;
  }

  private static boolean hasValidationConstraints(TypeElement type, Set<String> visited) {
    if (!visited.add(type.getQualifiedName().toString())) {
      return false;
    }
    if (type.getAnnotation(Valid.class) != null) {
      return true;
    }
    for (Element member : type.getEnclosedElements()) {
      if ((member.getKind().isField() || "RECORD_COMPONENT".equals(member.getKind().name()))
          && (ConstraintCodegen.hasAnyConstraint(member)
              || member.getAnnotation(Valid.class) != null)) {
        return true;
      }
    }
    return false;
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
