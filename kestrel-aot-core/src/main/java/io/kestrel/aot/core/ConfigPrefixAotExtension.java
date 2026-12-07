package io.kestrel.aot.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.tools.Diagnostic;

import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.annotations.ConfigPrefix;
import io.kestrel.aot.annotations.DefaultValue;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;

/**
 * AOT extension that generates zero-reflection {@code ConfigReader<T>} implementations for records
 * annotated with {@link ConfigPrefix} (or injected via {@link ConfigPrefix} parameters).
 */
@AutoService(KestrelAotExtension.class)
public class ConfigPrefixAotExtension implements KestrelAotExtension {

  private static final ClassName CONFIG_READER_CLASS = ClassName.get("io.kestrel", "ConfigReader");
  private static final ClassName CONFIG_EXCEPTION_CLASS =
      ClassName.get("io.kestrel.exception", "ConfigException");

  private @org.jspecify.annotations.Nullable ProcessingEnvironment processingEnv;
  private final Map<String, RecordEntry> records = new LinkedHashMap<>();
  private boolean hasErrors;

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
  }

  private ProcessingEnvironment requireEnv() {
    return java.util.Objects.requireNonNull(processingEnv);
  }

  @Override
  public boolean hasErrors() {
    return hasErrors;
  }

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(ConfigPrefix.class.getName(), DefaultValue.class.getName());
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    for (Element element : roundEnv.getElementsAnnotatedWith(ConfigPrefix.class)) {
      if (element instanceof TypeElement typeElement) {
        analyzeTypeAnnotatedRecord(typeElement);
      } else if (element instanceof VariableElement param) {
        analyzeParamAnnotatedRecord(param);
      }
    }
  }

  private void analyzeTypeAnnotatedRecord(TypeElement typeElement) {
    ConfigPrefix ann = typeElement.getAnnotation(ConfigPrefix.class);
    if (!validateRecordAccessibility(typeElement, typeElement, "@ConfigPrefix")) {
      return;
    }
    String prefix = ann.value().trim();
    if (prefix.isEmpty()) {
      reportError(
          "@ConfigPrefix on record must specify a non-blank prefix: "
              + typeElement.getQualifiedName(),
          typeElement);
      hasErrors = true;
      return;
    }
    registerRecord(typeElement, Optional.of(prefix));
  }

  private void analyzeParamAnnotatedRecord(VariableElement param) {
    TypeElement recordType = ConfigCodegen.targetRecordType(param.asType());
    if (recordType == null || !ConfigCodegen.isAccessibleRecord(recordType)) {
      String message =
          ConfigCodegen.isConfigRefType(param.asType())
              ? "@ConfigPrefix ConfigRef parameter must target a public record type: "
              : "@ConfigPrefix parameter must be a public record type: ";
      reportError(message + param.asType(), param);
      hasErrors = true;
      return;
    }
    Optional<String> effectivePrefix = ConfigCodegen.resolveConfigPrefix(param, requireEnv());
    if (effectivePrefix.isEmpty()) {
      reportError(
          "@ConfigPrefix on parameter requires a prefix value on the parameter or target record: "
              + param.getSimpleName(),
          param);
      hasErrors = true;
      return;
    }
    ConfigPrefix typeAnn = recordType.getAnnotation(ConfigPrefix.class);
    Optional<String> defaultPrefix =
        (typeAnn != null && !typeAnn.value().isBlank())
            ? Optional.of(typeAnn.value().trim())
            : Optional.empty();
    registerRecord(recordType, defaultPrefix);
  }

  private boolean validateRecordAccessibility(
      TypeElement recordType, Element errorAnchor, String contextLabel) {
    if (recordType == null
        || recordType.getKind() != javax.lang.model.element.ElementKind.RECORD
        || !ConfigCodegen.isAccessibleRecord(recordType)) {
      reportError(
          contextLabel + " is only supported on public records: " + errorAnchor.asType(),
          errorAnchor);
      hasErrors = true;
      return false;
    }
    return true;
  }

  private void registerRecord(TypeElement recordType, Optional<String> defaultPrefix) {
    String key = recordType.getQualifiedName().toString();
    RecordEntry existing = records.get(key);
    if (existing != null) {
      if (existing.defaultPrefix().isEmpty() && defaultPrefix.isPresent()) {
        records.put(key, new RecordEntry(recordType, defaultPrefix));
      }
      return;
    }
    records.put(key, new RecordEntry(recordType, defaultPrefix));
    for (RecordComponentElement component : recordType.getRecordComponents()) {
      TypeElement nested = ConfigCodegen.asRecordTypeElement(component.asType());
      if (nested != null && ConfigCodegen.isAccessibleRecord(nested)) {
        registerRecord(nested, Optional.empty());
      }
    }
  }

  @Override
  public void generate() throws IOException {
    if (records.isEmpty() || hasErrors) {
      return;
    }
    for (RecordEntry entry : records.values()) {
      TypeSpec readerSpec = buildReaderTypeSpec(entry);
      if (hasErrors) {
        return;
      }
      ClassName readerClass = ConfigCodegen.readerClassName(requireEnv(), entry.recordType());
      JavaFile.builder(readerClass.packageName(), readerSpec)
          .build()
          .writeTo(requireEnv().getFiler());
    }
  }

  private TypeSpec buildReaderTypeSpec(RecordEntry entry) {
    TypeElement recordType = entry.recordType();
    ClassName readerClass = ConfigCodegen.readerClassName(requireEnv(), recordType);
    TypeName recordTypeName = TypeName.get(recordType.asType());

    TypeSpec.Builder typeBuilder =
        TypeSpec.classBuilder(readerClass.simpleName())
            .addAnnotation(io.kestrel.aot.support.ElementSupport.generatedAnnotation())
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addSuperinterface(ParameterizedTypeName.get(CONFIG_READER_CLASS, recordTypeName))
            .addField(
                FieldSpec.builder(
                        readerClass, "INSTANCE", Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
                    .initializer("new $T()", readerClass)
                    .build());

    entry
        .defaultPrefix()
        .ifPresent(
            prefix -> {
              typeBuilder.addField(
                  FieldSpec.builder(
                          String.class,
                          "DEFAULT_PREFIX",
                          Modifier.PUBLIC,
                          Modifier.STATIC,
                          Modifier.FINAL)
                      .initializer("$S", prefix)
                      .build());
              typeBuilder.addMethod(
                  MethodSpec.methodBuilder("read")
                      .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                      .returns(recordTypeName)
                      .addParameter(ConfigCodegen.CONFIG_CLASS, "config")
                      .addStatement("return INSTANCE.read(config, DEFAULT_PREFIX)")
                      .build());
            });

    typeBuilder.addMethod(buildReadMethod(recordType, recordTypeName));
    return typeBuilder.build();
  }

  private MethodSpec buildReadMethod(TypeElement recordType, TypeName recordTypeName) {
    CodeBlock.Builder body = CodeBlock.builder();
    body.addStatement("var scoped = config.prefixed(prefix)");
    List<? extends RecordComponentElement> components = recordType.getRecordComponents();
    if (needsKeyPrefix(components)) {
      body.addStatement(
          "var keyPrefix = prefix.isBlank() ? $S : (prefix.endsWith($S) ? prefix : prefix + $S)",
          "",
          ".",
          ".");
    }

    List<String> argNames = new ArrayList<>(components.size());
    for (RecordComponentElement component : components) {
      String varName = "val_" + component.getSimpleName();
      argNames.add(varName);
      emitComponentRead(body, varName, component);
    }
    body.addStatement("return new $T($L)", recordTypeName, String.join(", ", argNames));

    return MethodSpec.methodBuilder("read")
        .addAnnotation(Override.class)
        .addModifiers(Modifier.PUBLIC)
        .returns(recordTypeName)
        .addParameter(ConfigCodegen.CONFIG_CLASS, "config")
        .addParameter(String.class, "prefix")
        .addCode(body.build())
        .build();
  }

  private boolean needsKeyPrefix(List<? extends RecordComponentElement> components) {
    for (RecordComponentElement component : components) {
      if (ConfigCodegen.asRecordTypeElement(component.asType()) != null) {
        return true;
      }
      if (!isOptionalType(component.asType())
          && component.getAnnotation(DefaultValue.class) == null) {
        return true;
      }
    }
    return false;
  }

  private void emitComponentRead(
      CodeBlock.Builder body, String varName, RecordComponentElement component) {
    TypeMirror componentType = component.asType();
    String exactName = component.getSimpleName().toString();
    String kebabName = ConfigCodegen.toKebabCase(exactName);
    DefaultValue defaultAnn = component.getAnnotation(DefaultValue.class);

    TypeElement nested = ConfigCodegen.asRecordTypeElement(componentType);
    if (nested != null) {
      emitNestedRecordRead(body, varName, component, nested, exactName, kebabName, defaultAnn);
      return;
    }

    if (isOptionalType(componentType)) {
      emitOptionalRead(body, varName, component, exactName, kebabName, defaultAnn);
      return;
    }

    Optional<ConfigCodegen.ScalarKind> kindOpt = ConfigCodegen.resolveScalarKind(componentType);
    if (kindOpt.isEmpty()) {
      reportError(
          "Unsupported @ConfigPrefix field type " + componentType + " on " + exactName, component);
      hasErrors = true;
      return;
    }

    CodeBlock lookup = buildLookupExpression(kindOpt.get(), kebabName, exactName);
    if (defaultAnn != null) {
      CodeBlock defLiteral =
          ConfigCodegen.emitDefaultLiteral(
              kindOpt.get(), defaultAnn.value(), component, requireEnv());
      body.add("var $L = $L.orElse(", varName, lookup);
      body.add(defLiteral);
      body.add(");\n");
    } else {
      body.addStatement(
          "var $L = $L.orElseThrow(() -> new $T($S + keyPrefix + $S))",
          varName,
          lookup,
          CONFIG_EXCEPTION_CLASS,
          "Missing required configuration key: ",
          kebabName);
    }
  }

  private void emitNestedRecordRead(
      CodeBlock.Builder body,
      String varName,
      RecordComponentElement component,
      TypeElement nested,
      String exactName,
      String kebabName,
      DefaultValue defaultAnn) {
    if (defaultAnn != null) {
      reportError("@DefaultValue is not supported on nested record field: " + exactName, component);
      hasErrors = true;
      return;
    }
    if (!ConfigCodegen.isAccessibleRecord(nested)) {
      reportError("Nested config record must be public: " + nested.getQualifiedName(), component);
      hasErrors = true;
      return;
    }
    ClassName nestedReader = ConfigCodegen.readerClassName(requireEnv(), nested);
    if (kebabName.equals(exactName)) {
      body.addStatement(
          "var $L = $T.INSTANCE.read(config, keyPrefix + $S)", varName, nestedReader, exactName);
      return;
    }
    String subPrefixVar = varName + "Prefix";
    String subCfgVar = varName + "Config";
    body.addStatement("var $L = keyPrefix + $S", subPrefixVar, kebabName);
    body.addStatement(
        "$T $L = key -> config.getString(key).or(() -> config.getString(key.startsWith($L + $S) ?"
            + " keyPrefix + $S + key.substring($L.length() + 1) : key))",
        ConfigCodegen.CONFIG_CLASS,
        subCfgVar,
        subPrefixVar,
        ".",
        exactName + ".",
        subPrefixVar);
    body.addStatement(
        "var $L = $T.INSTANCE.read($L, $L)", varName, nestedReader, subCfgVar, subPrefixVar);
  }

  private void emitOptionalRead(
      CodeBlock.Builder body,
      String varName,
      RecordComponentElement component,
      String exactName,
      String kebabName,
      DefaultValue defaultAnn) {
    if (defaultAnn != null) {
      reportError("@DefaultValue cannot be combined with Optional field: " + exactName, component);
      hasErrors = true;
      return;
    }
    DeclaredType dt = (DeclaredType) component.asType();
    if (dt.getTypeArguments().size() != 1) {
      reportError("Raw Optional is not supported on @ConfigPrefix field: " + exactName, component);
      hasErrors = true;
      return;
    }
    TypeMirror inner = dt.getTypeArguments().getFirst();
    Optional<ConfigCodegen.ScalarKind> kindOpt = ConfigCodegen.resolveScalarKind(inner);
    if (kindOpt.isEmpty()) {
      reportError(
          "Unsupported Optional component type " + component.asType() + " on " + exactName,
          component);
      hasErrors = true;
      return;
    }
    CodeBlock lookup = buildLookupExpression(kindOpt.get(), kebabName, exactName);
    body.addStatement("var $L = $L", varName, lookup);
  }

  private CodeBlock buildLookupExpression(
      ConfigCodegen.ScalarKind kind, String kebabName, String exactName) {
    if (kebabName.equals(exactName)) {
      return CodeBlock.of("scoped.$L($S)", kind.getterMethod, kebabName);
    }
    return CodeBlock.of(
        "scoped.$L($S).or(() -> scoped.$L($S))",
        kind.getterMethod,
        kebabName,
        kind.getterMethod,
        exactName);
  }

  private boolean isOptionalType(TypeMirror type) {
    return type instanceof DeclaredType dt
        && dt.asElement() instanceof TypeElement te
        && "java.util.Optional".equals(te.getQualifiedName().toString());
  }

  private void reportError(String message, Element element) {
    hasErrors = true;
    requireEnv().getMessager().printMessage(Diagnostic.Kind.ERROR, message, element);
  }

  private record RecordEntry(TypeElement recordType, Optional<String> defaultPrefix) {}
}
