package io.kestrel.aot.media.json;

import java.util.List;
import java.util.Optional;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;

import io.kestrel.aot.api.MediaGenerator;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;

/** Generates zero-reflection {@code MediaCodec<T>} fields and calls for JSON routes. */
public class JsonMediaGenerator implements MediaGenerator {

  private static final ClassName MEDIA_CODEC = ClassName.get("io.kestrel.media", "MediaCodec");
  private static final ClassName JSON_CODEC = ClassName.get("io.kestrel.media.json", "JsonCodec");
  private static final ClassName JSON_TYPES = ClassName.get("io.kestrel.media.json", "JsonTypes");

  @Override
  public void init(ProcessingEnvironment processingEnv) {}

  @Override
  public boolean supports(TypeMirror type, List<? extends AnnotationMirror> annotations) {
    if (type != null && "io.kestrel.ProblemDetail".equals(type.toString())) {
      return false;
    }
    return annotations.stream().anyMatch(this::isJsonMarker);
  }

  private boolean isJsonMarker(AnnotationMirror ann) {
    String name = ann.getAnnotationType().toString();
    if ("io.kestrel.aot.annotations.Text".equals(name)) {
      return false;
    }
    if ("io.kestrel.json.Json".equals(name) || name.endsWith(".Json")) {
      return true;
    }
    return ann.getAnnotationType().asElement().getAnnotationMirrors().stream()
        .anyMatch(m -> m.getAnnotationType().toString().endsWith(".MediaMarker"));
  }

  @Override
  public Optional<FieldSpec> generateStaticField(String fieldName, TypeMirror type) {
    TypeName typeName = TypeName.get(type);

    return Optional.of(
        FieldSpec.builder(
                ParameterizedTypeName.get(MEDIA_CODEC, typeName.box()),
                fieldName,
                Modifier.PRIVATE,
                Modifier.STATIC,
                Modifier.FINAL)
            .initializer("$T.of($L)", JSON_CODEC, generateTypeConstruction(type))
            .build());
  }

  private CodeBlock generateTypeConstruction(TypeMirror type) {
    if (type instanceof ArrayType arrayType) {
      return CodeBlock.of(
          "$T.arrayOf($L)", JSON_TYPES, generateTypeConstruction(arrayType.getComponentType()));
    }
    String typeStr = type.toString();
    if (typeStr.startsWith("java.util.List") || typeStr.startsWith("java.util.Set")) {
      return generateCollectionConstruction(type);
    }
    if (typeStr.startsWith("java.util.Map")) {
      return generateMapConstruction(type);
    }
    return generateGenericOrSimpleConstruction(type);
  }

  private CodeBlock generateGenericOrSimpleConstruction(TypeMirror type) {
    if (type instanceof DeclaredType dt && !dt.getTypeArguments().isEmpty()) {
      return generateGenericConstruction(dt);
    }
    return CodeBlock.of("$T.class", TypeName.get(type).box());
  }

  private CodeBlock generateGenericConstruction(DeclaredType dt) {
    CodeBlock.Builder builder = CodeBlock.builder();
    builder.add(
        "$T.parameterized($T.class", JSON_TYPES, ClassName.get((TypeElement) dt.asElement()));
    for (TypeMirror arg : dt.getTypeArguments()) {
      builder.add(", $L", generateTypeConstruction(arg));
    }
    return builder.add(")").build();
  }

  private CodeBlock generateCollectionConstruction(TypeMirror type) {
    if (type instanceof DeclaredType dt && !dt.getTypeArguments().isEmpty()) {
      String method = type.toString().startsWith("java.util.List") ? "listOf" : "setOf";
      return CodeBlock.of(
          "$T.$L($L)", JSON_TYPES, method, generateTypeConstruction(dt.getTypeArguments().get(0)));
    }
    return CodeBlock.of("$T.class", TypeName.get(type).box());
  }

  private CodeBlock generateMapConstruction(TypeMirror type) {
    if (type instanceof DeclaredType dt && dt.getTypeArguments().size() == 2) {
      return CodeBlock.of(
          "$T.mapOf($L)", JSON_TYPES, generateTypeConstruction(dt.getTypeArguments().get(1)));
    }
    return CodeBlock.of("$T.class", TypeName.get(type).box());
  }

  @Override
  public CodeBlock generateRead(String fieldName, String requestVarName, TypeMirror type) {
    return CodeBlock.of("$L.body($L)", requestVarName, fieldName);
  }

  @Override
  public CodeBlock generateWrite(
      String fieldName, String responseVarName, CodeBlock valueExpression) {
    return CodeBlock.builder()
        .addStatement("$L.send($L, $L)", responseVarName, valueExpression, fieldName)
        .build();
  }
}
