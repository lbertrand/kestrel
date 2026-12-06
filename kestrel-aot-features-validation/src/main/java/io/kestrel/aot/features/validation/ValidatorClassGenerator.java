package io.kestrel.aot.features.validation;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;

import io.kestrel.aot.support.ElementSupport;
import io.kestrel.aot.validation.Valid;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import org.jspecify.annotations.Nullable;

/** Generates zero-reflection {@code *_Validator} classes for records and POJOs. */
final class ValidatorClassGenerator {

  private static final TypeName VIOLATION_LIST_TYPE =
      ParameterizedTypeName.get(ClassName.get(List.class), ConstraintCodegen.VIOLATION_CLASS);
  private static final ClassName VALIDATOR_INTERFACE =
      ClassName.get("io.kestrel.validation", "Validator");

  private ValidatorClassGenerator() {}

  static void generate(TypeElement targetType, ProcessingEnvironment env, Set<String> validTargets)
      throws IOException {
    if (!isAccessibleConcreteType(targetType, env)) {
      return;
    }
    List<PropertySpec> properties = resolveProperties(targetType, env);
    if (properties == null) {
      return;
    }

    ClassName validatorName = ConstraintCodegen.validatorClassName(env, targetType);
    TypeName targetTypeName = TypeName.get(targetType.asType());
    TypeSpec.Builder typeBuilder =
        TypeSpec.classBuilder(validatorName)
            .addAnnotation(ElementSupport.generatedAnnotation())
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addSuperinterface(ParameterizedTypeName.get(VALIDATOR_INTERFACE, targetTypeName))
            .addField(
                FieldSpec.builder(
                        validatorName, "INSTANCE", Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
                    .initializer("new $T()", validatorName)
                    .build());

    CodeBlock.Builder validateIntoBody = CodeBlock.builder();
    boolean ok = true;
    for (PropertySpec prop : properties) {
      ok &= emitPropertyValidation(prop, validateIntoBody, typeBuilder, env, validTargets);
    }
    if (!ok) {
      return;
    }
    validateIntoBody.addStatement("return violations");

    addValidatorMethods(typeBuilder, targetTypeName, validateIntoBody.build());
    JavaFile.builder(validatorName.packageName(), typeBuilder.build())
        .build()
        .writeTo(env.getFiler());
  }

  private static boolean emitPropertyValidation(
      PropertySpec prop,
      CodeBlock.Builder body,
      TypeSpec.Builder typeBuilder,
      ProcessingEnvironment env,
      Set<String> validTargets) {
    boolean hasConstraints = ConstraintCodegen.hasAnyConstraint(prop.element());
    boolean hasValid = prop.element().getAnnotation(Valid.class) != null;
    if (!hasConstraints && !hasValid) {
      return true;
    }

    String varName = "prop_" + prop.name();
    body.addStatement("$T $L = value.$L()", TypeName.get(prop.type()), varName, prop.accessor());
    boolean ok = true;
    if (hasConstraints) {
      CodeBlock fieldExpr = CodeBlock.of("prefix + $S", prop.name());
      ok &=
          ConstraintCodegen.validateAndEmitConstraints(
              new ConstraintCodegen.EmitContext(
                  prop.element(),
                  prop.type(),
                  varName,
                  fieldExpr,
                  body,
                  typeBuilder,
                  ConstraintCodegen.toPatternFieldName(prop.name()),
                  env,
                  null));
    }
    if (hasValid) {
      ok &= emitCascadingValidation(prop, varName, body, env, validTargets);
    }
    return ok;
  }

  private static boolean emitCascadingValidation(
      PropertySpec prop,
      String varName,
      CodeBlock.Builder body,
      ProcessingEnvironment env,
      Set<String> validTargets) {
    if (ConstraintCodegen.isCollectionType(prop.type(), env)) {
      TypeMirror elemType = ConstraintCodegen.extractSingleTypeArg(prop.type());
      TypeElement elemEl = elemType != null ? asCustomDeclaredType(elemType) : null;
      if (elemType == null
          || elemEl == null
          || !validTargets.contains(elemEl.getQualifiedName().toString())) {
        ConstraintCodegen.reportError(
            env,
            "@Valid collection element type cannot be validated: " + prop.type(),
            prop.element());
        return false;
      }
      ClassName elemValidator = ConstraintCodegen.validatorClassName(env, elemEl);
      body.beginControlFlow("if ($L != null)", varName);
      body.addStatement("int idx = 0");
      body.beginControlFlow("for ($T item : $L)", TypeName.get(elemType), varName);
      body.beginControlFlow("if (item != null)");
      body.addStatement(
          "violations = $T.validateInto(item, prefix + $S + idx + $S, violations)",
          elemValidator,
          prop.name() + "[",
          "].");
      body.endControlFlow();
      body.addStatement("idx++");
      body.endControlFlow();
      body.endControlFlow();
      return true;
    }

    TypeElement nestedEl = asCustomDeclaredType(prop.type());
    if (nestedEl == null || !validTargets.contains(nestedEl.getQualifiedName().toString())) {
      ConstraintCodegen.reportError(
          env, "@Valid property type cannot be validated: " + prop.type(), prop.element());
      return false;
    }
    ClassName nestedValidator = ConstraintCodegen.validatorClassName(env, nestedEl);
    body.beginControlFlow("if ($L != null)", varName);
    body.addStatement(
        "violations = $T.validateInto($L, prefix + $S, violations)",
        nestedValidator,
        varName,
        prop.name() + ".");
    body.endControlFlow();
    return true;
  }

  private static void addValidatorMethods(
      TypeSpec.Builder typeBuilder, TypeName targetType, CodeBlock validateIntoBody) {
    typeBuilder.addMethod(
        MethodSpec.methodBuilder("validate")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .returns(VIOLATION_LIST_TYPE)
            .addParameter(targetType, "value")
            .addStatement("return validateValue(value)")
            .build());

    typeBuilder.addMethod(
        MethodSpec.methodBuilder("validateValue")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(VIOLATION_LIST_TYPE)
            .addParameter(targetType, "value")
            .beginControlFlow("if (value == null)")
            .addStatement(
                "return $T.of(new $T($S, $S, $S))",
                List.class,
                ConstraintCodegen.VIOLATION_CLASS,
                "value",
                "must not be null",
                "NotNull")
            .endControlFlow()
            .addStatement("$T violations = validateInto(value, $S, null)", VIOLATION_LIST_TYPE, "")
            .addStatement(
                "return violations == null ? $T.of() : $T.copyOf(violations)",
                List.class,
                List.class)
            .build());

    typeBuilder.addMethod(
        MethodSpec.methodBuilder("validateInto")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(VIOLATION_LIST_TYPE)
            .addParameter(targetType, "value")
            .addParameter(String.class, "prefix")
            .addParameter(VIOLATION_LIST_TYPE, "violations")
            .addCode(validateIntoBody)
            .build());
    addAddViolationHelper(typeBuilder);
  }

  private static void addAddViolationHelper(TypeSpec.Builder typeBuilder) {
    typeBuilder.addMethod(
        MethodSpec.methodBuilder("addViolation")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(VIOLATION_LIST_TYPE)
            .addParameter(VIOLATION_LIST_TYPE, "violations")
            .addParameter(String.class, "field")
            .addParameter(String.class, "message")
            .addParameter(String.class, "rule")
            .beginControlFlow("if (violations == null)")
            .addStatement("violations = new $T<>()", ArrayList.class)
            .endControlFlow()
            .addStatement(
                "violations.add(new $T(field, message, rule))", ConstraintCodegen.VIOLATION_CLASS)
            .addStatement("return violations")
            .build());
  }

  private static boolean isAccessibleConcreteType(TypeElement type, ProcessingEnvironment env) {
    if (type.getModifiers().contains(Modifier.ABSTRACT)
        || (type.getKind() != ElementKind.CLASS && type.getKind() != ElementKind.RECORD)) {
      ConstraintCodegen.reportError(
          env,
          "@Valid target must be a concrete class or record: " + type.getQualifiedName(),
          type);
      return false;
    }
    Element current = type;
    while (current != null && !(current instanceof PackageElement)) {
      if (!current.getModifiers().contains(Modifier.PUBLIC)) {
        ConstraintCodegen.reportError(
            env, "@Valid target must be public: " + type.getQualifiedName(), type);
        return false;
      }
      if (current instanceof TypeElement te
          && te.getNestingKind().isNested()
          && !te.getModifiers().contains(Modifier.STATIC)) {
        ConstraintCodegen.reportError(
            env, "@Valid nested target must be static: " + type.getQualifiedName(), type);
        return false;
      }
      current = current.getEnclosingElement();
    }
    return true;
  }

  private static @Nullable List<PropertySpec> resolveProperties(
      TypeElement type, ProcessingEnvironment env) {
    if (type.getKind() == ElementKind.RECORD) {
      List<PropertySpec> props = new ArrayList<>();
      for (RecordComponentElement comp : type.getRecordComponents()) {
        String name = comp.getSimpleName().toString();
        props.add(new PropertySpec(comp, name, comp.asType(), name));
      }
      return props;
    }
    List<PropertySpec> props = new ArrayList<>();
    for (Element enclosed : type.getEnclosedElements()) {
      if (!(enclosed instanceof VariableElement field)
          || field.getKind() != ElementKind.FIELD
          || field.getModifiers().contains(Modifier.STATIC)) {
        continue;
      }
      if (!ConstraintCodegen.hasAnyConstraint(field) && field.getAnnotation(Valid.class) == null) {
        continue;
      }
      String getter = findPublicGetter(type, field);
      if (getter == null) {
        ConstraintCodegen.reportError(
            env,
            "Validated POJO field '" + field.getSimpleName() + "' requires a public getter",
            field);
        return null;
      }
      props.add(new PropertySpec(field, field.getSimpleName().toString(), field.asType(), getter));
    }
    return props;
  }

  private static @Nullable String findPublicGetter(TypeElement type, VariableElement field) {
    String fieldName = field.getSimpleName().toString();
    String cap = Character.toUpperCase(fieldName.charAt(0)) + fieldName.substring(1);
    String getCandidate = "get" + cap;
    for (Element enclosed : type.getEnclosedElements()) {
      if (enclosed instanceof ExecutableElement method
          && method.getParameters().isEmpty()
          && method.getModifiers().contains(Modifier.PUBLIC)
          && !method.getModifiers().contains(Modifier.STATIC)) {
        String name = method.getSimpleName().toString();
        if (getCandidate.equals(name)) {
          return name;
        }
      }
    }
    return null;
  }

  static @Nullable TypeElement asCustomDeclaredType(TypeMirror type) {
    if (type instanceof DeclaredType dt && dt.asElement() instanceof TypeElement te) {
      String qn = te.getQualifiedName().toString();
      if (!qn.startsWith("java.") && !qn.startsWith("javax.")) {
        return te;
      }
    }
    return null;
  }

  private record PropertySpec(Element element, String name, TypeMirror type, String accessor) {}
}
