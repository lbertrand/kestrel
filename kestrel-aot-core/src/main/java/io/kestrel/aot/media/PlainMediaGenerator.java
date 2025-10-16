package io.kestrel.aot.media;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Types;

import io.kestrel.aot.api.MediaGenerator;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;

/** Basic support for String and primitive media (text/plain). */
@AutoService(MediaGenerator.class)
public class PlainMediaGenerator implements MediaGenerator {

  private Types types;

  private static final Set<String> SUPPORTED_TYPES =
      Set.of(
          "java.lang.String",
          "int",
          "java.lang.Integer",
          "long",
          "java.lang.Long",
          "double",
          "java.lang.Double",
          "boolean",
          "java.lang.Boolean",
          "float",
          "java.lang.Float",
          "short",
          "java.lang.Short",
          "byte",
          "java.lang.Byte");

  @Override
  public void init(ProcessingEnvironment env) {
    this.types = env.getTypeUtils();
  }

  @Override
  public boolean supports(TypeMirror type, List<? extends AnnotationMirror> annotations) {
    if (!annotations.isEmpty()) {
      return annotations.stream()
          .anyMatch(
              ann -> "io.kestrel.aot.annotations.Text".equals(ann.getAnnotationType().toString()));
    }

    // Fallback for Smart Defaults
    return SUPPORTED_TYPES.contains(type.toString());
  }

  @Override
  public Optional<FieldSpec> generateStaticField(String suggestedFieldName, TypeMirror type) {
    return Optional.empty();
  }

  @Override
  public CodeBlock generateRead(String fieldName, String requestVarName, TypeMirror targetType) {
    if ("java.lang.String".equals(targetType.toString())) {
      return CodeBlock.of("$L.body()", requestVarName);
    }
    if (targetType.getKind().isPrimitive()) {
      return CodeBlock.of(
          "$L.body($T.class)",
          requestVarName,
          types.boxedClass((javax.lang.model.type.PrimitiveType) targetType));
    }
    return CodeBlock.of("$L.body($T.class)", requestVarName, targetType);
  }

  @Override
  public CodeBlock generateWrite(
      String fieldName, String responseVarName, CodeBlock valueExpression) {
    com.palantir.javapoet.ClassName headers =
        com.palantir.javapoet.ClassName.get("io.kestrel.http", "HttpHeaderNames");
    com.palantir.javapoet.ClassName mimeTypes =
        com.palantir.javapoet.ClassName.get("io.kestrel", "MimeTypes");

    return CodeBlock.builder()
        .addStatement(
            "$L.header($T.CONTENT_TYPE, $T.TEXT_PLAIN)", responseVarName, headers, mimeTypes)
        .addStatement("$L.send(String.valueOf($L))", responseVarName, valueExpression)
        .build();
  }
}
