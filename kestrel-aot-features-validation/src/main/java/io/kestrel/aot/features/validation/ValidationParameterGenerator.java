package io.kestrel.aot.features.validation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeMirror;

import io.kestrel.aot.api.ParameterValidatorGenerator;
import io.kestrel.aot.validation.NotNull;
import io.kestrel.aot.validation.Valid;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import org.jspecify.annotations.Nullable;

/**
 * Compile-time {@link ParameterValidatorGenerator} emitting direct {@code
 * *_Validator.validateOrThrow} and parameter-constraint checks inside generated {@code
 * *_RouteProvider} handlers.
 */
@AutoService(ParameterValidatorGenerator.class)
public class ValidationParameterGenerator implements ParameterValidatorGenerator {

  private static final TypeName VIOLATION_LIST_TYPE =
      ParameterizedTypeName.get(ClassName.get(List.class), ConstraintCodegen.VIOLATION_CLASS);

  private @Nullable ProcessingEnvironment processingEnv;
  private final Map<TypeSpec.Builder, Integer> patternCounters = new HashMap<>();

  private ProcessingEnvironment requireEnv() {
    return Objects.requireNonNull(processingEnv, "ProcessingEnvironment not initialized");
  }

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
  }

  @Override
  public Optional<CodeBlock> generateParameterValidation(
      VariableElement param, String argName, TypeSpec.Builder providerBuilder) {
    CodeBlock.Builder out = CodeBlock.builder();
    boolean generated = false;

    if (param.getAnnotation(Valid.class) != null) {
      if (!emitValidParamCheck(param, argName, out)) {
        return Optional.empty();
      }
      generated = true;
    }

    if (ConstraintCodegen.hasAnyConstraint(param)) {
      emitDirectParameterChecks(param, argName, providerBuilder, out);
      generated = true;
    }

    return generated ? Optional.of(out.build()) : Optional.empty();
  }

  private boolean emitValidParamCheck(
      VariableElement param, String argName, CodeBlock.Builder out) {
    if (isListOrSet(param.asType())) {
      TypeMirror elemType = ConstraintCodegen.extractSingleTypeArg(param.asType());
      TypeElement elemEl =
          elemType != null ? ValidatorClassGenerator.asCustomDeclaredType(elemType) : null;
      if (elemEl == null) {
        ConstraintCodegen.reportError(
            requireEnv(),
            "@Valid collection parameter element must be a non-JDK class or record: "
                + param.asType(),
            param);
        return false;
      }
      ClassName validatorClass = ConstraintCodegen.validatorClassName(requireEnv(), elemEl);
      String listViolations = argName + "ItemsViolations";
      String idxVar = argName + "Idx";
      out.beginControlFlow("if ($L != null)", argName);
      out.addStatement("$T $L = null", VIOLATION_LIST_TYPE, listViolations);
      out.addStatement("int $L = 0", idxVar);
      out.beginControlFlow("for (var kestrelItem : $L)", argName);
      out.beginControlFlow("if (kestrelItem != null)");
      out.beginControlFlow(
          "for (var kestrelV : $T.INSTANCE.validate(kestrelItem))", validatorClass);
      out.beginControlFlow("if ($L == null)", listViolations);
      out.addStatement("$L = new $T<>()", listViolations, ArrayList.class);
      out.endControlFlow();
      out.addStatement(
          "$L.add(new $T($S + $L + $S + kestrelV.field(), kestrelV.message(), kestrelV.rule()))",
          listViolations,
          ConstraintCodegen.VIOLATION_CLASS,
          "[",
          idxVar,
          "].");
      out.endControlFlow();
      out.endControlFlow();
      out.addStatement("$L++", idxVar);
      out.endControlFlow();
      out.beginControlFlow("if ($L != null)", listViolations);
      out.addStatement(
          "throw new $T($L)", ConstraintCodegen.CONSTRAINT_EXCEPTION_CLASS, listViolations);
      out.endControlFlow();
      out.endControlFlow();
      return true;
    }

    TypeElement target = ValidatorClassGenerator.asCustomDeclaredType(param.asType());
    if (target == null) {
      ConstraintCodegen.reportError(
          requireEnv(),
          "@Valid parameter must be a non-JDK class or record: " + param.asType(),
          param);
      return false;
    }
    ClassName validatorClass = ConstraintCodegen.validatorClassName(requireEnv(), target);
    out.addStatement("$T.INSTANCE.validateOrThrow($L)", validatorClass, argName);
    return true;
  }

  private boolean isListOrSet(TypeMirror type) {
    return ConstraintCodegen.isSubtypeOf(type, "java.util.List", requireEnv())
        || ConstraintCodegen.isSubtypeOf(type, "java.util.Set", requireEnv());
  }

  private void emitDirectParameterChecks(
      VariableElement param,
      String argName,
      TypeSpec.Builder providerBuilder,
      CodeBlock.Builder out) {
    String paramName = param.getSimpleName().toString();
    String violationsVar = argName + "Violations";
    out.addStatement("$T $L = null", VIOLATION_LIST_TYPE, violationsVar);

    TypeMirror rawType = param.asType();
    boolean isOptional = rawType.toString().startsWith("java.util.Optional");
    TypeMirror valueType = isOptional ? ConstraintCodegen.extractSingleTypeArg(rawType) : rawType;
    if (valueType == null) {
      ConstraintCodegen.reportError(
          requireEnv(), "Unsupported Optional parameter type for validation: " + rawType, param);
      return;
    }

    if (isOptional) {
      emitOptionalParameterChecks(
          param, argName, paramName, valueType, providerBuilder, out, violationsVar);
    } else {
      String patternField = nextPatternFieldName(providerBuilder, paramName);
      ConstraintCodegen.validateAndEmitConstraints(
          new ConstraintCodegen.EmitContext(
              param,
              valueType,
              argName,
              CodeBlock.of("$S", paramName),
              out,
              providerBuilder,
              patternField,
              requireEnv(),
              violationsVar));
    }
    out.beginControlFlow("if ($L != null)", violationsVar);
    out.addStatement(
        "throw new $T($L)", ConstraintCodegen.CONSTRAINT_EXCEPTION_CLASS, violationsVar);
    out.endControlFlow();
  }

  private void emitOptionalParameterChecks(
      VariableElement param,
      String argName,
      String paramName,
      TypeMirror valueType,
      TypeSpec.Builder providerBuilder,
      CodeBlock.Builder checks,
      String violationsVar) {
    NotNull notNull = param.getAnnotation(NotNull.class);
    if (notNull != null) {
      checks.beginControlFlow("if ($L.isEmpty())", argName);
      ConstraintCodegen.emitAddViolation(
          checks, violationsVar, CodeBlock.of("$S", paramName), notNull.message(), "NotNull");
      checks.endControlFlow();
    }
    String unwrappedVar = argName + "Val";
    checks.beginControlFlow("if ($L.isPresent())", argName);
    checks.addStatement("var $L = $L.get()", unwrappedVar, argName);
    String patternField = nextPatternFieldName(providerBuilder, paramName);
    ConstraintCodegen.validateAndEmitConstraints(
        new ConstraintCodegen.EmitContext(
            param,
            valueType,
            unwrappedVar,
            CodeBlock.of("$S", paramName),
            checks,
            providerBuilder,
            patternField,
            requireEnv(),
            violationsVar));
    checks.endControlFlow();
  }

  private String nextPatternFieldName(TypeSpec.Builder providerBuilder, String paramName) {
    int count = patternCounters.merge(providerBuilder, 1, Integer::sum);
    return ConstraintCodegen.toPatternFieldName(paramName + "_" + count);
  }
}
