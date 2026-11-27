package io.kestrel.aot.features.mapping;

import java.util.List;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;

import com.palantir.javapoet.CodeBlock;
import org.jspecify.annotations.Nullable;

/** Internal compile-time model types for AOT record mapper generation. */
final class MapperModels {

  private MapperModels() {}

  record MapperSpec(
      TypeElement interfaceType, List<Collaborator> collaborators, List<MethodPlan> methods) {}

  record Collaborator(TypeElement type, String fieldName) {}

  record ParamSpec(String name, TypeMirror type) {}

  sealed interface MethodPlan permits RecordMethodPlan, ContainerMethodPlan {
    ExecutableElement method();

    TypeMirror returnType();
  }

  record RecordMethodPlan(
      ExecutableElement method,
      List<ParamSpec> params,
      TypeMirror returnType,
      TypeElement targetRecord,
      List<ComponentBinding> bindings,
      List<String> requiredNonNullParams)
      implements MethodPlan {}

  record ContainerMethodPlan(
      ExecutableElement method,
      String paramName,
      TypeMirror paramType,
      TypeMirror returnType,
      ContainerKind kind,
      TypeMirror sourceElemType,
      TypeMirror targetElemType,
      ElementPlan elementPlan)
      implements MethodPlan {}

  enum ContainerKind {
    LIST,
    SET,
    OPTIONAL
  }

  sealed interface ElementPlan
      permits SelfCallElement, CollaboratorCallElement, DirectRecordElement, IdentityElement {}

  record SelfCallElement(String methodName) implements ElementPlan {}

  record CollaboratorCallElement(String fieldName, String methodName) implements ElementPlan {}

  record DirectRecordElement(TypeElement targetRecord, List<ComponentBinding> bindings)
      implements ElementPlan {}

  record IdentityElement() implements ElementPlan {}

  record ComponentBinding(String targetName, CodeBlock expression) {}

  record DelegateMethod(
      @Nullable String ownerField,
      String methodName,
      TypeMirror paramType,
      TypeMirror returnType) {}
}
