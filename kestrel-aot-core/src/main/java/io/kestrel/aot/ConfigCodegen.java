package io.kestrel.aot;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.tools.Diagnostic;

import io.kestrel.Config;
import io.kestrel.aot.annotations.ConfigPrefix;
import io.kestrel.aot.annotations.Value;
import io.kestrel.exception.ConfigException;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeName;

final class ConfigCodegen {

  static final ClassName CONFIG_CLASS = ClassName.get("io.kestrel", "Config");
  static final ClassName CONFIG_REF_CLASS = ClassName.get("io.kestrel", "ConfigRef");

  private static final Map<String, ScalarKind> SCALAR_KINDS =
      Map.of(
          "java.lang.String", ScalarKind.STRING,
          "java.lang.Integer", ScalarKind.INT,
          "java.lang.Long", ScalarKind.LONG,
          "java.lang.Double", ScalarKind.DOUBLE,
          "java.lang.Boolean", ScalarKind.BOOLEAN,
          "java.time.Duration", ScalarKind.DURATION);

  enum ScalarKind {
    STRING("getString"),
    INT("getInt"),
    LONG("getLong"),
    DOUBLE("getDouble"),
    BOOLEAN("getBoolean"),
    DURATION("getDuration"),
    STRING_LIST("getList");

    final String getterMethod;

    ScalarKind(String getterMethod) {
      this.getterMethod = getterMethod;
    }
  }

  private ConfigCodegen() {}

  static ClassName readerClassName(ProcessingEnvironment env, TypeElement recordType) {
    String pkg = env.getElementUtils().getPackageOf(recordType).getQualifiedName().toString();
    List<String> names = new ArrayList<>();
    Element current = recordType;
    while (current != null && !(current instanceof PackageElement)) {
      names.addFirst(current.getSimpleName().toString());
      current = current.getEnclosingElement();
    }
    return ClassName.get(pkg, String.join("_", names) + "_ConfigReader");
  }

  static String toKebabCase(String name) {
    return name.replaceAll("([a-z0-9])([A-Z])", "$1-$2").toLowerCase(Locale.ROOT);
  }

  static TypeElement asRecordTypeElement(TypeMirror type) {
    if (type instanceof DeclaredType dt
        && dt.asElement() instanceof TypeElement te
        && te.getKind() == ElementKind.RECORD) {
      return te;
    }
    return null;
  }

  static boolean isAccessibleRecord(TypeElement recordType) {
    Element current = recordType;
    while (current != null && !(current instanceof PackageElement)) {
      if (!current.getModifiers().contains(Modifier.PUBLIC)) {
        return false;
      }
      current = current.getEnclosingElement();
    }
    return true;
  }

  static boolean isConfigRefType(TypeMirror type) {
    return type instanceof DeclaredType dt
        && dt.asElement() instanceof TypeElement te
        && CONFIG_REF_CLASS.toString().equals(te.getQualifiedName().toString());
  }

  static TypeMirror unwrapConfigRef(TypeMirror type) {
    if (isConfigRefType(type)
        && type instanceof DeclaredType dt
        && dt.getTypeArguments().size() == 1) {
      return dt.getTypeArguments().getFirst();
    }
    return null;
  }

  static TypeElement targetRecordType(TypeMirror type) {
    if (isConfigRefType(type)) {
      TypeMirror unwrapped = unwrapConfigRef(type);
      return unwrapped != null ? asRecordTypeElement(unwrapped) : null;
    }
    return asRecordTypeElement(type);
  }

  static Optional<String> resolveConfigPrefix(VariableElement param, ProcessingEnvironment env) {
    ConfigPrefix paramAnn = param.getAnnotation(ConfigPrefix.class);
    if (paramAnn != null && !paramAnn.value().isBlank()) {
      return Optional.of(paramAnn.value().trim());
    }
    TypeElement recordType = targetRecordType(param.asType());
    if (recordType != null) {
      ConfigPrefix typeAnn = recordType.getAnnotation(ConfigPrefix.class);
      if (typeAnn != null && !typeAnn.value().isBlank()) {
        return Optional.of(typeAnn.value().trim());
      }
    }
    return Optional.empty();
  }

  static boolean isConfigRecordParam(VariableElement param) {
    if (param.getAnnotation(ConfigPrefix.class) != null || isConfigRefType(param.asType())) {
      return true;
    }
    TypeElement recordType = asRecordTypeElement(param.asType());
    return recordType != null && recordType.getAnnotation(ConfigPrefix.class) != null;
  }

  static Optional<ScalarKind> resolveScalarKind(TypeMirror type) {
    if (type instanceof DeclaredType dt
        && "java.util.List".equals(dt.asElement().toString())
        && dt.getTypeArguments().size() == 1
        && "java.lang.String".equals(dt.getTypeArguments().getFirst().toString())) {
      return Optional.of(ScalarKind.STRING_LIST);
    }
    return Optional.ofNullable(SCALAR_KINDS.get(TypeName.get(type).box().toString()));
  }

  static void emitValueInjection(
      CodeBlock.Builder body,
      String varName,
      String configVar,
      VariableElement param,
      Value v,
      ProcessingEnvironment env) {
    Optional<ScalarKind> kindOpt = resolveScalarKind(param.asType());
    if (kindOpt.isEmpty()) {
      env.getMessager()
          .printMessage(
              Diagnostic.Kind.ERROR, "Unsupported @Value parameter type: " + param.asType(), param);
      return;
    }
    ScalarKind kind = kindOpt.get();
    String defaultValue = v.defaultValue();
    CodeBlock defaultExpr =
        defaultValue.isEmpty()
            ? emitEmptyDefault(kind)
            : emitDefaultLiteral(kind, defaultValue, param, env);
    body.add("var $L = $L.$L($S).orElse(", varName, configVar, kind.getterMethod, v.value());
    body.add(defaultExpr);
    body.add(");\n");
  }

  static Optional<List<? extends VariableElement>> resolveControllerConstructor(
      TypeElement controller, ProcessingEnvironment env) {
    List<ExecutableElement> allCtors =
        controller.getEnclosedElements().stream()
            .filter(e -> e.getKind() == ElementKind.CONSTRUCTOR)
            .map(ExecutableElement.class::cast)
            .toList();
    List<ExecutableElement> publicCtors =
        allCtors.stream().filter(c -> c.getModifiers().contains(Modifier.PUBLIC)).toList();

    ExecutableElement chosen = pickConstructor(controller, allCtors, publicCtors, env);
    if (chosen == null) {
      return Optional.empty();
    }
    return validateConstructorParams(controller, chosen, env)
        ? Optional.of(chosen.getParameters())
        : Optional.empty();
  }

  private static ExecutableElement pickConstructor(
      TypeElement controller,
      List<ExecutableElement> allCtors,
      List<ExecutableElement> publicCtors,
      ProcessingEnvironment env) {
    if (publicCtors.isEmpty()) {
      Optional<ExecutableElement> fallbackNoArg =
          allCtors.stream().filter(c -> c.getParameters().isEmpty()).findFirst();
      if (fallbackNoArg.isPresent()) {
        return fallbackNoArg.get();
      }
      env.getMessager()
          .printMessage(
              Diagnostic.Kind.ERROR,
              "Controller must declare a public constructor: " + controller.getQualifiedName(),
              controller);
      return null;
    }
    if (publicCtors.size() == 1) {
      return publicCtors.getFirst();
    }
    List<ExecutableElement> parameterized =
        publicCtors.stream().filter(c -> !c.getParameters().isEmpty()).toList();
    if (parameterized.size() == 1) {
      return parameterized.getFirst();
    }
    env.getMessager()
        .printMessage(
            Diagnostic.Kind.ERROR,
            "Ambiguous public constructors in controller: " + controller.getQualifiedName(),
            controller);
    return null;
  }

  private static boolean validateConstructorParams(
      TypeElement controller, ExecutableElement ctor, ProcessingEnvironment env) {
    for (VariableElement param : ctor.getParameters()) {
      boolean valid =
          CONFIG_CLASS.toString().equals(param.asType().toString())
              || param.getAnnotation(Value.class) != null
              || isConfigRecordParam(param);
      if (!valid) {
        env.getMessager()
            .printMessage(
                Diagnostic.Kind.ERROR,
                "Unsupported constructor parameter '"
                    + param.getSimpleName()
                    + "' of type "
                    + param.asType()
                    + " in controller "
                    + controller.getQualifiedName(),
                param);
        return false;
      }
    }
    return true;
  }

  static void emitControllerInstantiation(
      MethodSpec.Builder configureMethod,
      TypeElement controller,
      List<? extends VariableElement> ctorParams,
      String configVar,
      ProcessingEnvironment env) {
    if (ctorParams.isEmpty()) {
      configureMethod.addStatement("var controller = new $T()", controller);
      return;
    }
    CodeBlock.Builder body = CodeBlock.builder();
    List<String> args = new ArrayList<>(ctorParams.size());
    for (int i = 0; i < ctorParams.size(); i++) {
      VariableElement param = ctorParams.get(i);
      String varName = "ctorArg" + i;
      if (CONFIG_CLASS.toString().equals(param.asType().toString())) {
        args.add(configVar);
      } else if (param.getAnnotation(Value.class) != null) {
        emitValueInjection(body, varName, configVar, param, param.getAnnotation(Value.class), env);
        args.add(varName);
      } else {
        emitRecordRead(body, varName, configVar, param, env);
        args.add(varName);
      }
    }
    body.addStatement("var controller = new $T($L)", controller, String.join(", ", args));
    configureMethod.addCode(body.build());
  }

  static void emitRecordRead(
      CodeBlock.Builder body,
      String varName,
      String configVar,
      VariableElement param,
      ProcessingEnvironment env) {
    boolean isRef = isConfigRefType(param.asType());
    TypeElement recordType = targetRecordType(param.asType());
    Optional<String> prefixOpt = resolveConfigPrefix(param, env);
    if (recordType == null || !isAccessibleRecord(recordType) || prefixOpt.isEmpty()) {
      if (isRef && param.getAnnotation(ConfigPrefix.class) == null) {
        env.getMessager()
            .printMessage(
                Diagnostic.Kind.ERROR,
                "ConfigRef parameter must target a public @ConfigPrefix record: " + param.asType(),
                param);
      }
      body.addStatement("$T $L = null", TypeName.get(param.asType()), varName);
      return;
    }
    ClassName readerClass = readerClassName(env, recordType);
    if (isRef) {
      body.addStatement(
          "var $L = $L.watch($S, $T.INSTANCE)", varName, configVar, prefixOpt.get(), readerClass);
    } else {
      body.addStatement(
          "var $L = $T.INSTANCE.read($L, $S)", varName, readerClass, configVar, prefixOpt.get());
    }
  }

  static CodeBlock emitEmptyDefault(ScalarKind kind) {
    return switch (kind) {
      case INT -> CodeBlock.of("0");
      case LONG -> CodeBlock.of("0L");
      case DOUBLE -> CodeBlock.of("0.0");
      case BOOLEAN -> CodeBlock.of("false");
      case DURATION -> CodeBlock.of("$T.ZERO", Duration.class);
      case STRING_LIST -> CodeBlock.of("$T.of()", List.class);
      case STRING -> CodeBlock.of("$S", "");
    };
  }

  static CodeBlock emitDefaultLiteral(
      ScalarKind kind, String rawDefault, Element source, ProcessingEnvironment env) {
    try {
      Config single = Config.fromMap(Map.of("value", rawDefault));
      return switch (kind) {
        case STRING -> CodeBlock.of("$S", rawDefault);
        case INT -> CodeBlock.of("$L", single.getInt("value").orElseThrow());
        case LONG -> CodeBlock.of("$LL", single.getLong("value").orElseThrow());
        case DOUBLE -> CodeBlock.of("$L", single.getDouble("value").orElseThrow());
        case BOOLEAN -> CodeBlock.of("$L", single.getBoolean("value").orElseThrow());
        case DURATION -> emitDurationLiteral(single.getDuration("value").orElseThrow());
        case STRING_LIST -> emitListLiteral(single.getList("value").orElseThrow());
      };
    } catch (ConfigException e) {
      env.getMessager()
          .printMessage(
              Diagnostic.Kind.ERROR,
              "Invalid default value '" + rawDefault + "' for type " + kind + ": " + e.getMessage(),
              source);
      return CodeBlock.of("null");
    }
  }

  private static CodeBlock emitDurationLiteral(Duration d) {
    if (d.isZero()) {
      return CodeBlock.of("$T.ZERO", Duration.class);
    }
    if (d.getNano() == 0) {
      return CodeBlock.of("$T.ofSeconds($LL)", Duration.class, d.getSeconds());
    }
    long nanos = d.toNanos();
    if (nanos % 1_000_000L == 0) {
      return CodeBlock.of("$T.ofMillis($LL)", Duration.class, d.toMillis());
    }
    return CodeBlock.of("$T.ofNanos($LL)", Duration.class, nanos);
  }

  private static CodeBlock emitListLiteral(List<String> values) {
    if (values.isEmpty()) {
      return CodeBlock.of("$T.of()", List.class);
    }
    CodeBlock.Builder builder = CodeBlock.builder().add("$T.of(", List.class);
    for (int i = 0; i < values.size(); i++) {
      if (i > 0) {
        builder.add(", ");
      }
      builder.add("$S", values.get(i));
    }
    return builder.add(")").build();
  }
}
