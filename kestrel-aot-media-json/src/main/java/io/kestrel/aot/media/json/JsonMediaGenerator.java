package io.kestrel.aot.media.json;

import java.util.List;
import java.util.Optional;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Types;

import io.kestrel.aot.api.MediaGenerator;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;

public class JsonMediaGenerator implements MediaGenerator {

  private ProcessingEnvironment processingEnv;
  private Types typeUtils;

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
    this.typeUtils = processingEnv.getTypeUtils();
  }

  @Override
  public boolean supports(TypeMirror type, List<? extends AnnotationMirror> annotations) {
    return annotations.stream().anyMatch(this::isJsonMarker);
  }

  private boolean isJsonMarker(AnnotationMirror ann) {
    String name = ann.getAnnotationType().toString();
    if ("io.kestrel.json.Json".equals(name) || name.endsWith(".Json")) {
      return true;
    }
    return ann.getAnnotationType().asElement().getAnnotationMirrors().stream()
        .anyMatch(m -> m.getAnnotationType().toString().endsWith(".MediaMarker"));
  }

  @Override
  public Optional<FieldSpec> generateStaticField(String fieldName, TypeMirror type) {
    ClassName jsonType = ClassName.get("io.avaje.jsonb", "JsonType");
    TypeName typeName = TypeName.get(type);

    return Optional.of(
        FieldSpec.builder(
                ParameterizedTypeName.get(jsonType, typeName.box()),
                fieldName,
                Modifier.PRIVATE,
                Modifier.STATIC,
                Modifier.FINAL)
            .initializer(
                "$T.type($L)",
                ClassName.get("io.kestrel.aot.media.json", "AotJsonRuntime"),
                generateTypeConstruction(type))
            .build());
  }

  private CodeBlock generateTypeConstruction(TypeMirror type) {
    String typeStr = type.toString();
    ClassName typesClass = ClassName.get("io.avaje.jsonb", "Types");

    if (typeStr.startsWith("java.util.List") || typeStr.startsWith("java.util.Set")) {
      return generateCollectionConstruction(type, typesClass);
    }
    if (typeStr.startsWith("java.util.Map")) {
      return generateMapConstruction(type, typesClass);
    }
    return generateGenericOrSimpleConstruction(type, typesClass);
  }

  private CodeBlock generateGenericOrSimpleConstruction(TypeMirror type, ClassName typesClass) {
    if (type instanceof DeclaredType dt && !dt.getTypeArguments().isEmpty()) {
      return generateGenericConstruction(dt, typesClass);
    }
    return CodeBlock.of("$T.class", TypeName.get(type).box());
  }

  private CodeBlock generateGenericConstruction(DeclaredType dt, ClassName typesClass) {
    CodeBlock.Builder builder = CodeBlock.builder();
    builder.add(
        "$T.newParameterizedType($T.class",
        typesClass,
        ClassName.get((TypeElement) dt.asElement()));
    for (TypeMirror arg : dt.getTypeArguments()) {
      builder.add(", $L", generateTypeConstruction(arg));
    }
    return builder.add(")").build();
  }

  private CodeBlock generateCollectionConstruction(TypeMirror type, ClassName typesClass) {
    if (type instanceof DeclaredType dt && !dt.getTypeArguments().isEmpty()) {
      String method = type.toString().startsWith("java.util.List") ? "listOf" : "setOf";
      return CodeBlock.of(
          "$T.$L($L)", typesClass, method, generateTypeConstruction(dt.getTypeArguments().get(0)));
    }
    return CodeBlock.of("$T.class", TypeName.get(type).box());
  }

  private CodeBlock generateMapConstruction(TypeMirror type, ClassName typesClass) {
    if (type instanceof DeclaredType dt && dt.getTypeArguments().size() == 2) {
      return CodeBlock.of(
          "$T.mapOf($L)", typesClass, generateTypeConstruction(dt.getTypeArguments().get(1)));
    }
    return CodeBlock.of("$T.class", TypeName.get(type).box());
  }

  @Override
  public CodeBlock generateRead(String fieldName, String requestVarName, TypeMirror type) {
    return CodeBlock.of("$L.fromJson($L.inputStream())", fieldName, requestVarName);
  }

  @Override
  public CodeBlock generateWrite(
      String fieldName, String responseVarName, CodeBlock valueExpression) {
    return CodeBlock.builder()
        .addStatement(
            "$L.header($T.CONTENT_TYPE, $T.APPLICATION_JSON)",
            responseVarName,
            ClassName.get("io.kestrel.http", "HttpHeaderNames"),
            ClassName.get("io.kestrel", "MimeTypes"))
        .addStatement(
            "$L.toJson($L, $L.outputStream())", fieldName, valueExpression, responseVarName)
        .build();
  }
}
