package io.kestrel.aot.features.validation;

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
      TypeElement target = ValidatorClassGenerator.asCustomDeclaredType(param.asType());
      if (target == null) {
        ConstraintCodegen.reportError(
            requireEnv(),
            "@Valid parameter must be a non-JDK class or record: " + param.asType(),
            param);
        return Optional.empty();
      }
      ClassName validatorClass = ConstraintCodegen.validatorClassName(requireEnv(), target);
      out.addStatement("$T.INSTANCE.validateOrThrow($L)", validatorClass, argName);
      generated = true;
    }

    if (ConstraintCodegen.hasAnyConstraint(param)) {
      emitDirectParameterChecks(param, argName, providerBuilder, out);
      generated = true;
    }

    return generated ? Optional.of(out.build()) : Optional.empty();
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

    CodeBlock.Builder checks = newHelperScopedBlock(violationsVar);
    if (isOptional) {
      emitOptionalParameterChecks(param, argName, paramName, valueType, providerBuilder, checks);
    } else {
      String patternField = nextPatternFieldName(providerBuilder, paramName);
      ConstraintCodegen.validateAndEmitConstraints(
          new ConstraintCodegen.EmitContext(
              param,
              valueType,
              argName,
              CodeBlock.of("$S", paramName),
              checks,
              providerBuilder,
              patternField,
              requireEnv()));
    }
    out.add(rewriteViolationsHelperCalls(checks.build(), violationsVar));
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
      CodeBlock.Builder checks) {
    NotNull notNull = param.getAnnotation(NotNull.class);
    if (notNull != null) {
      checks.beginControlFlow("if ($L.isEmpty())", argName);
      checks.addStatement(
          "violations = addViolation(violations, $S, $S, $S)",
          paramName,
          notNull.message(),
          "NotNull");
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
            requireEnv()));
    checks.endControlFlow();
  }

  private static CodeBlock.Builder newHelperScopedBlock(String ignored) {
    return CodeBlock.builder();
  }

  private static CodeBlock rewriteViolationsHelperCalls(CodeBlock raw, String violationsVar) {
    String code = raw.toString();
    StringBuilder fixed = new StringBuilder();
    for (String line : code.split("\n", -1)) {
      if (line.contains("violations = addViolation(violations, ")) {
        String indent = line.substring(0, line.indexOf("violations"));
        String args =
            line.substring(
                line.indexOf("violations = addViolation(violations, ")
                    + "violations = addViolation(violations, ".length(),
                line.lastIndexOf(");"));
        fixed
            .append(indent)
            .append("if (")
            .append(violationsVar)
            .append(" == null) {\n")
            .append(indent)
            .append("  ")
            .append(violationsVar)
            .append(" = new java.util.ArrayList<>();\n")
            .append(indent)
            .append("}\n")
            .append(indent)
            .append(violationsVar)
            .append(".add(new io.kestrel.exception.ConstraintViolation(")
            .append(args)
            .append("));\n");
      } else if (!line.isEmpty()) {
        fixed.append(line).append("\n");
      }
    }
    return CodeBlock.of("$L", fixed.toString());
  }

  private String nextPatternFieldName(TypeSpec.Builder providerBuilder, String paramName) {
    int count = patternCounters.merge(providerBuilder, 1, Integer::sum);
    return ConstraintCodegen.toPatternFieldName(paramName + "_" + count);
  }
}
