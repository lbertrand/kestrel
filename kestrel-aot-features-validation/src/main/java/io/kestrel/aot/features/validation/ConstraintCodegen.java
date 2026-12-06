package io.kestrel.aot.features.validation;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Locale;
import java.util.Set;
import java.util.regex.PatternSyntaxException;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;

import io.kestrel.aot.support.ElementSupport;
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

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.TypeSpec;
import org.jspecify.annotations.Nullable;

/** Compile-time constraint validation and JavaPoet check emission. */
final class ConstraintCodegen {

  static final ClassName VALIDATION_CLASS = ClassName.get("io.kestrel.validation", "Validation");
  static final ClassName VIOLATION_CLASS =
      ClassName.get("io.kestrel.exception", "ConstraintViolation");
  static final ClassName CONSTRAINT_EXCEPTION_CLASS =
      ClassName.get("io.kestrel.exception", "KestrelConstraintException");

  private static final Set<String> NUMERIC_OBJECTS =
      Set.of(
          "java.lang.Byte",
          "java.lang.Short",
          "java.lang.Integer",
          "java.lang.Long",
          "java.lang.Float",
          "java.lang.Double",
          "java.math.BigInteger",
          "java.math.BigDecimal");

  record EmitContext(
      Element target,
      TypeMirror valueType,
      String valueExpr,
      CodeBlock fieldExpr,
      CodeBlock.Builder body,
      TypeSpec.Builder ownerBuilder,
      String patternFieldName,
      ProcessingEnvironment env,
      @Nullable String directViolationsVar) {}

  private ConstraintCodegen() {}

  static ClassName validatorClassName(ProcessingEnvironment env, TypeElement targetType) {
    String pkg = env.getElementUtils().getPackageOf(targetType).getQualifiedName().toString();
    return ClassName.get(pkg, ElementSupport.enclosingSafeName(targetType, "_Validator"));
  }

  static boolean hasAnyConstraint(Element element) {
    return element.getAnnotation(NotNull.class) != null
        || element.getAnnotation(NotBlank.class) != null
        || element.getAnnotation(NotEmpty.class) != null
        || element.getAnnotation(Size.class) != null
        || element.getAnnotation(Min.class) != null
        || element.getAnnotation(Max.class) != null
        || element.getAnnotation(Positive.class) != null
        || element.getAnnotation(PositiveOrZero.class) != null
        || element.getAnnotation(Pattern.class) != null
        || element.getAnnotation(Email.class) != null;
  }

  static boolean validateAndEmitConstraints(EmitContext ctx) {
    boolean ok = true;
    NotNull notNull = ctx.target().getAnnotation(NotNull.class);
    if (notNull != null) {
      ok &= emitNotNull(ctx, notNull.message());
    }
    NotBlank notBlank = ctx.target().getAnnotation(NotBlank.class);
    if (notBlank != null) {
      ok &= emitNotBlank(ctx, notBlank.message());
    }
    NotEmpty notEmpty = ctx.target().getAnnotation(NotEmpty.class);
    if (notEmpty != null) {
      ok &= emitNotEmpty(ctx, notEmpty.message());
    }
    Size size = ctx.target().getAnnotation(Size.class);
    if (size != null) {
      ok &= emitSize(ctx, size);
    }
    ok &= emitNumericConstraints(ctx);
    ok &= emitPatternAndEmail(ctx);
    return ok;
  }

  private static boolean emitNumericConstraints(EmitContext ctx) {
    boolean ok = true;
    Min min = ctx.target().getAnnotation(Min.class);
    if (min != null) {
      String msg =
          min.message().isEmpty()
              ? "must be greater than or equal to " + min.value()
              : min.message();
      ok &= emitNumericComparison(ctx, "<", min.value(), msg, "Min");
    }
    Max max = ctx.target().getAnnotation(Max.class);
    if (max != null) {
      String msg =
          max.message().isEmpty() ? "must be less than or equal to " + max.value() : max.message();
      ok &= emitNumericComparison(ctx, ">", max.value(), msg, "Max");
    }
    Positive positive = ctx.target().getAnnotation(Positive.class);
    if (positive != null) {
      ok &= emitNumericComparison(ctx, "<=", 0L, positive.message(), "Positive");
    }
    PositiveOrZero positiveOrZero = ctx.target().getAnnotation(PositiveOrZero.class);
    if (positiveOrZero != null) {
      ok &= emitNumericComparison(ctx, "<", 0L, positiveOrZero.message(), "PositiveOrZero");
    }
    return ok;
  }

  private static boolean emitPatternAndEmail(EmitContext ctx) {
    boolean ok = true;
    Pattern pattern = ctx.target().getAnnotation(Pattern.class);
    if (pattern != null) {
      ok &= emitPattern(ctx, pattern);
    }
    Email email = ctx.target().getAnnotation(Email.class);
    if (email != null) {
      ok &= emitEmail(ctx, email.message());
    }
    return ok;
  }

  private static boolean emitNotNull(EmitContext ctx, String message) {
    if (ctx.valueType().getKind().isPrimitive()) {
      reportError(
          ctx.env(),
          "@NotNull cannot be applied to primitive type " + ctx.valueType(),
          ctx.target());
      return false;
    }
    emitCheck(ctx, CodeBlock.of("$L == null", ctx.valueExpr()), message, "NotNull");
    return true;
  }

  private static boolean emitNotBlank(EmitContext ctx, String message) {
    if (!isString(ctx.valueType())) {
      reportError(
          ctx.env(), "@NotBlank requires String type, found " + ctx.valueType(), ctx.target());
      return false;
    }
    emitCheck(
        ctx,
        CodeBlock.of("$L == null || $L.isBlank()", ctx.valueExpr(), ctx.valueExpr()),
        message,
        "NotBlank");
    return true;
  }

  private static boolean emitNotEmpty(EmitContext ctx, String message) {
    CodeBlock lengthExpr = resolveSizeExpression(ctx.valueType(), ctx.valueExpr(), ctx.env());
    if (lengthExpr == null) {
      reportError(ctx.env(), "@NotEmpty is not supported on type " + ctx.valueType(), ctx.target());
      return false;
    }
    emitCheck(
        ctx,
        CodeBlock.of("$L == null || $L == 0", ctx.valueExpr(), lengthExpr),
        message,
        "NotEmpty");
    return true;
  }

  private static boolean emitSize(EmitContext ctx, Size size) {
    if (size.min() < 0 || size.min() > size.max()) {
      reportError(
          ctx.env(),
          "@Size invalid bounds: min=" + size.min() + ", max=" + size.max(),
          ctx.target());
      return false;
    }
    CodeBlock lengthExpr = resolveSizeExpression(ctx.valueType(), ctx.valueExpr(), ctx.env());
    if (lengthExpr == null) {
      reportError(ctx.env(), "@Size is not supported on type " + ctx.valueType(), ctx.target());
      return false;
    }
    String message =
        size.message().isEmpty()
            ? "size must be between " + size.min() + " and " + size.max()
            : size.message();
    emitCheck(
        ctx,
        CodeBlock.of(
            "$L != null && ($L < $L || $L > $L)",
            ctx.valueExpr(),
            lengthExpr,
            size.min(),
            lengthExpr,
            size.max()),
        message,
        "Size");
    return true;
  }

  private static boolean emitNumericComparison(
      EmitContext ctx, String op, long threshold, String message, String rule) {
    TypeMirror type = ctx.valueType();
    if (!isNumeric(type)) {
      reportError(ctx.env(), "@" + rule + " requires a numeric type, found " + type, ctx.target());
      return false;
    }
    String valueExpr = ctx.valueExpr();
    CodeBlock condition;
    if ("java.math.BigDecimal".equals(type.toString())) {
      condition =
          CodeBlock.of(
              "$L != null && $L.compareTo($T.valueOf($LL)) $L 0",
              valueExpr,
              valueExpr,
              BigDecimal.class,
              threshold,
              op);
    } else if ("java.math.BigInteger".equals(type.toString())) {
      condition =
          CodeBlock.of(
              "$L != null && $L.compareTo($T.valueOf($LL)) $L 0",
              valueExpr,
              valueExpr,
              BigInteger.class,
              threshold,
              op);
    } else if (type.getKind().isPrimitive()) {
      condition = CodeBlock.of("$L $L $LL", valueExpr, op, threshold);
    } else {
      condition = CodeBlock.of("$L != null && $L $L $LL", valueExpr, valueExpr, op, threshold);
    }
    emitCheck(ctx, condition, message, rule);
    return true;
  }

  private static boolean emitPattern(EmitContext ctx, Pattern pattern) {
    if (!isString(ctx.valueType())) {
      reportError(
          ctx.env(), "@Pattern requires String type, found " + ctx.valueType(), ctx.target());
      return false;
    }
    try {
      java.util.regex.Pattern.compile(pattern.regexp());
    } catch (PatternSyntaxException e) {
      reportError(
          ctx.env(), "@Pattern invalid regular expression: " + e.getMessage(), ctx.target());
      return false;
    }
    ctx.ownerBuilder()
        .addField(
            FieldSpec.builder(
                    java.util.regex.Pattern.class,
                    ctx.patternFieldName(),
                    Modifier.PRIVATE,
                    Modifier.STATIC,
                    Modifier.FINAL)
                .initializer("$T.compile($S)", java.util.regex.Pattern.class, pattern.regexp())
                .build());
    String message =
        pattern.message().isEmpty() ? "must match \"" + pattern.regexp() + "\"" : pattern.message();
    emitCheck(
        ctx,
        CodeBlock.of(
            "$L != null && !$L.matcher($L).matches()",
            ctx.valueExpr(),
            ctx.patternFieldName(),
            ctx.valueExpr()),
        message,
        "Pattern");
    return true;
  }

  private static boolean emitEmail(EmitContext ctx, String message) {
    if (!isString(ctx.valueType())) {
      reportError(ctx.env(), "@Email requires String type, found " + ctx.valueType(), ctx.target());
      return false;
    }
    emitCheck(
        ctx,
        CodeBlock.of(
            "$L != null && !$T.isValidEmail($L)",
            ctx.valueExpr(),
            VALIDATION_CLASS,
            ctx.valueExpr()),
        message,
        "Email");
    return true;
  }

  private static void emitCheck(EmitContext ctx, CodeBlock condition, String message, String rule) {
    ctx.body().beginControlFlow("if ($L)", condition);
    emitAddViolation(ctx.body(), ctx.directViolationsVar(), ctx.fieldExpr(), message, rule);
    ctx.body().endControlFlow();
  }

  static void emitAddViolation(
      CodeBlock.Builder body,
      @Nullable String directViolationsVar,
      CodeBlock fieldExpr,
      String message,
      String rule) {
    if (directViolationsVar == null) {
      body.addStatement(
          "violations = addViolation(violations, $L, $S, $S)", fieldExpr, message, rule);
      return;
    }
    body.beginControlFlow("if ($L == null)", directViolationsVar);
    body.addStatement("$L = new $T<>()", directViolationsVar, java.util.ArrayList.class);
    body.endControlFlow();
    body.addStatement(
        "$L.add(new $T($L, $S, $S))",
        directViolationsVar,
        VIOLATION_CLASS,
        fieldExpr,
        message,
        rule);
  }

  static @Nullable CodeBlock resolveSizeExpression(
      TypeMirror type, String valueExpr, ProcessingEnvironment env) {
    if (isString(type)) {
      return CodeBlock.of("$L.length()", valueExpr);
    }
    if (type instanceof ArrayType) {
      return CodeBlock.of("$L.length", valueExpr);
    }
    if (isSubtypeOf(type, "java.util.Collection", env) || isSubtypeOf(type, "java.util.Map", env)) {
      return CodeBlock.of("$L.size()", valueExpr);
    }
    return null;
  }

  static boolean isCollectionType(TypeMirror type, ProcessingEnvironment env) {
    return type instanceof DeclaredType && isSubtypeOf(type, "java.util.Collection", env);
  }

  static @Nullable TypeMirror extractSingleTypeArg(TypeMirror type) {
    if (type instanceof DeclaredType dt && dt.getTypeArguments().size() == 1) {
      return dt.getTypeArguments().getFirst();
    }
    return null;
  }

  static boolean isSubtypeOf(TypeMirror type, String rawTarget, ProcessingEnvironment env) {
    Elements elements = env.getElementUtils();
    Types types = env.getTypeUtils();
    TypeElement target = elements.getTypeElement(rawTarget);
    if (target == null || !(type instanceof DeclaredType)) {
      return false;
    }
    return types.isAssignable(types.erasure(type), types.erasure(target.asType()));
  }

  static boolean isString(TypeMirror type) {
    return "java.lang.String".equals(type.toString());
  }

  private static boolean isNumeric(TypeMirror type) {
    TypeKind kind = type.getKind();
    if (kind == TypeKind.BYTE
        || kind == TypeKind.SHORT
        || kind == TypeKind.INT
        || kind == TypeKind.LONG
        || kind == TypeKind.FLOAT
        || kind == TypeKind.DOUBLE) {
      return true;
    }
    return NUMERIC_OBJECTS.contains(type.toString());
  }

  static String toPatternFieldName(String prefix) {
    return "PATTERN_" + prefix.replaceAll("[^a-zA-Z0-9_]", "_").toUpperCase(Locale.ROOT);
  }

  static void reportError(ProcessingEnvironment env, String message, Element element) {
    env.getMessager().printMessage(Diagnostic.Kind.ERROR, message, element);
  }
}
