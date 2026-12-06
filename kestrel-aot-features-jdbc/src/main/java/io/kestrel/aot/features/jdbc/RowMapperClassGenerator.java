package io.kestrel.aot.features.jdbc;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.tools.Diagnostic;

import io.kestrel.aot.jdbc.Column;
import io.kestrel.aot.support.ElementSupport;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import org.jspecify.annotations.Nullable;

final class RowMapperClassGenerator {

  private static final ClassName ROW_CLASS = ClassName.get("io.kestrel.jdbc", "Row");
  private static final ClassName ROW_MAPPER_CLASS = ClassName.get("io.kestrel.jdbc", "RowMapper");

  private static final Map<TypeKind, String> PRIMITIVE_READERS =
      Map.of(
          TypeKind.INT, "getInt",
          TypeKind.LONG, "getLong",
          TypeKind.DOUBLE, "getDouble",
          TypeKind.FLOAT, "getFloat",
          TypeKind.SHORT, "getShort",
          TypeKind.BOOLEAN, "getBoolean");

  private static final Map<String, String> OBJECT_READERS =
      Map.ofEntries(
          Map.entry("java.lang.String", "getString"),
          Map.entry("java.lang.Integer", "getNullableInt"),
          Map.entry("java.lang.Long", "getNullableLong"),
          Map.entry("java.lang.Double", "getNullableDouble"),
          Map.entry("java.lang.Float", "getNullableFloat"),
          Map.entry("java.lang.Short", "getNullableShort"),
          Map.entry("java.lang.Boolean", "getNullableBoolean"),
          Map.entry("java.math.BigDecimal", "getBigDecimal"),
          Map.entry("java.time.Instant", "getInstant"),
          Map.entry("java.time.LocalDate", "getLocalDate"),
          Map.entry("java.time.LocalDateTime", "getLocalDateTime"),
          Map.entry("java.util.UUID", "getUuid"));

  private static final Map<String, String> OPTIONAL_READERS =
      Map.ofEntries(
          Map.entry("java.lang.String", "getOptionalString"),
          Map.entry("java.lang.Integer", "getOptionalInt"),
          Map.entry("java.lang.Long", "getOptionalLong"),
          Map.entry("java.lang.Double", "getOptionalDouble"),
          Map.entry("java.lang.Float", "getOptionalFloat"),
          Map.entry("java.lang.Short", "getOptionalShort"),
          Map.entry("java.lang.Boolean", "getOptionalBoolean"),
          Map.entry("java.math.BigDecimal", "getOptionalBigDecimal"),
          Map.entry("java.time.Instant", "getOptionalInstant"),
          Map.entry("java.time.LocalDate", "getOptionalLocalDate"),
          Map.entry("java.time.LocalDateTime", "getOptionalLocalDateTime"),
          Map.entry("java.util.UUID", "getOptionalUuid"));

  private RowMapperClassGenerator() {}

  static boolean isSupportedComponent(RecordComponentElement component, ProcessingEnvironment env) {
    TypeMirror type = component.asType();
    if (isDirectReaderSupported(type) || isEnumType(type)) {
      return true;
    }
    if (isOptionalType(type)) {
      DeclaredType dt = (DeclaredType) type;
      if (dt.getTypeArguments().size() != 1) {
        env.getMessager()
            .printMessage(
                Diagnostic.Kind.ERROR,
                "Raw Optional is not supported on @RowMapped field: " + component.getSimpleName(),
                component);
        return false;
      }
      TypeMirror inner = dt.getTypeArguments().getFirst();
      if (isOptionalInnerSupported(inner) || isEnumType(inner)) {
        return true;
      }
    }
    env.getMessager()
        .printMessage(
            Diagnostic.Kind.ERROR,
            "Unsupported @RowMapped field type " + type + " on " + component.getSimpleName(),
            component);
    return false;
  }

  static void generate(TypeElement recordType, ProcessingEnvironment env) throws IOException {
    ClassName mapperClass = mapperClassName(env, recordType);
    TypeName targetType = TypeName.get(recordType.asType());

    TypeSpec.Builder typeBuilder =
        TypeSpec.classBuilder(mapperClass.simpleName())
            .addAnnotation(ElementSupport.generatedAnnotation())
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addSuperinterface(ParameterizedTypeName.get(ROW_MAPPER_CLASS, targetType))
            .addField(
                FieldSpec.builder(
                        mapperClass, "INSTANCE", Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
                    .initializer("new $T()", mapperClass)
                    .build())
            .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build())
            .addMethod(buildMapMethod(recordType, targetType));

    JavaFile.builder(mapperClass.packageName(), typeBuilder.build())
        .build()
        .writeTo(env.getFiler());
  }

  private static MethodSpec buildMapMethod(TypeElement recordType, TypeName targetType) {
    CodeBlock.Builder body = CodeBlock.builder();
    List<? extends RecordComponentElement> components = recordType.getRecordComponents();
    List<String> argNames = new ArrayList<>(components.size());

    for (RecordComponentElement component : components) {
      String varName = "val_" + component.getSimpleName();
      argNames.add(varName);
      emitRead(body, varName, component);
    }
    body.addStatement("return new $T($L)", targetType, String.join(", ", argNames));

    return MethodSpec.methodBuilder("map")
        .addAnnotation(Override.class)
        .addModifiers(Modifier.PUBLIC)
        .returns(targetType)
        .addParameter(ROW_CLASS, "row")
        .addCode(body.build())
        .build();
  }

  private static void emitRead(
      CodeBlock.Builder body, String varName, RecordComponentElement component) {
    TypeMirror type = component.asType();
    String colName = resolveColumnName(component);

    String primitiveMethod = PRIMITIVE_READERS.get(type.getKind());
    if (primitiveMethod != null) {
      body.addStatement("var $L = row.$L($S)", varName, primitiveMethod, colName);
      return;
    }
    if (isByteArray(type)) {
      body.addStatement("var $L = row.getBytes($S)", varName, colName);
      return;
    }
    if (isEnumType(type)) {
      String rawVar = "raw_" + component.getSimpleName();
      body.addStatement("var $L = row.getString($S)", rawVar, colName);
      body.addStatement(
          "var $L = $L != null ? $T.valueOf($L) : null",
          varName,
          rawVar,
          TypeName.get(type),
          rawVar);
      return;
    }
    if (isOptionalType(type)) {
      emitOptionalRead(body, varName, (DeclaredType) type, colName);
      return;
    }
    String qn = qualifiedName(type);
    String method = OBJECT_READERS.get(qn);
    body.addStatement("var $L = row.$L($S)", varName, method, colName);
  }

  private static void emitOptionalRead(
      CodeBlock.Builder body, String varName, DeclaredType optionalType, String colName) {
    TypeMirror inner = optionalType.getTypeArguments().getFirst();
    if (isByteArray(inner)) {
      body.addStatement("var $L = row.getOptionalBytes($S)", varName, colName);
      return;
    }
    if (isEnumType(inner)) {
      body.addStatement(
          "var $L = row.getOptionalString($S).map($T::valueOf)",
          varName,
          colName,
          TypeName.get(inner));
      return;
    }
    String method = OPTIONAL_READERS.get(qualifiedName(inner));
    body.addStatement("var $L = row.$L($S)", varName, method, colName);
  }

  static String resolveColumnName(RecordComponentElement component) {
    Column col = component.getAnnotation(Column.class);
    if (col != null) {
      return col.value().trim();
    }
    return toSnakeCase(component.getSimpleName().toString());
  }

  private static String toSnakeCase(String name) {
    return name.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
  }

  static ClassName mapperClassName(ProcessingEnvironment env, TypeElement recordType) {
    String pkg = env.getElementUtils().getPackageOf(recordType).getQualifiedName().toString();
    List<String> names = new ArrayList<>();
    Element current = recordType;
    while (current != null && !(current instanceof PackageElement)) {
      names.addFirst(current.getSimpleName().toString());
      current = current.getEnclosingElement();
    }
    return ClassName.get(pkg, String.join("_", names) + "_RowMapper");
  }

  private static boolean isDirectReaderSupported(TypeMirror type) {
    if (PRIMITIVE_READERS.containsKey(type.getKind()) || isByteArray(type)) {
      return true;
    }
    String qn = qualifiedName(type);
    return qn != null && OBJECT_READERS.containsKey(qn);
  }

  private static boolean isOptionalInnerSupported(TypeMirror inner) {
    if (isByteArray(inner)) {
      return true;
    }
    String qn = qualifiedName(inner);
    return qn != null && OPTIONAL_READERS.containsKey(qn);
  }

  private static boolean isByteArray(TypeMirror type) {
    return type instanceof ArrayType at && at.getComponentType().getKind() == TypeKind.BYTE;
  }

  private static boolean isEnumType(TypeMirror type) {
    return type instanceof DeclaredType dt
        && dt.asElement() instanceof TypeElement te
        && te.getKind() == ElementKind.ENUM;
  }

  private static boolean isOptionalType(TypeMirror type) {
    return "java.util.Optional".equals(qualifiedName(type));
  }

  private static @Nullable String qualifiedName(TypeMirror type) {
    if (type instanceof DeclaredType dt && dt.asElement() instanceof TypeElement te) {
      return te.getQualifiedName().toString();
    }
    return null;
  }
}
