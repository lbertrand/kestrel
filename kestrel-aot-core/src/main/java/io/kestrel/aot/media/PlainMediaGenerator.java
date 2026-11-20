package io.kestrel.aot.media;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.type.TypeMirror;

import io.kestrel.aot.api.MediaGenerator;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;

/** Basic support for String and primitive media (text/plain). */
@AutoService(MediaGenerator.class)
public class PlainMediaGenerator implements MediaGenerator {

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

  private static final Map<String, String> PRIMITIVE_PARSERS =
      Map.ofEntries(
          Map.entry("int", "Integer.parseInt($L.body())"),
          Map.entry("java.lang.Integer", "Integer.parseInt($L.body())"),
          Map.entry("long", "Long.parseLong($L.body())"),
          Map.entry("java.lang.Long", "Long.parseLong($L.body())"),
          Map.entry("double", "Double.parseDouble($L.body())"),
          Map.entry("java.lang.Double", "Double.parseDouble($L.body())"),
          Map.entry("boolean", "Boolean.parseBoolean($L.body())"),
          Map.entry("java.lang.Boolean", "Boolean.parseBoolean($L.body())"),
          Map.entry("float", "Float.parseFloat($L.body())"),
          Map.entry("java.lang.Float", "Float.parseFloat($L.body())"),
          Map.entry("short", "Short.parseShort($L.body())"),
          Map.entry("java.lang.Short", "Short.parseShort($L.body())"),
          Map.entry("byte", "Byte.parseByte($L.body())"),
          Map.entry("java.lang.Byte", "Byte.parseByte($L.body())"));

  @Override
  public void init(ProcessingEnvironment env) {}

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
    String format = PRIMITIVE_PARSERS.getOrDefault(targetType.toString(), "$L.body()");
    return CodeBlock.of(format, requestVarName);
  }

  @Override
  public CodeBlock generateWrite(
      String fieldName, String responseVarName, CodeBlock valueExpression) {
    ClassName headers = ClassName.get("io.kestrel.http", "HttpHeaderNames");
    ClassName mimeTypes = ClassName.get("io.kestrel", "MimeTypes");

    return CodeBlock.builder()
        .addStatement(
            "$L.header($T.CONTENT_TYPE, $T.TEXT_PLAIN)", responseVarName, headers, mimeTypes)
        .addStatement("$L.send(String.valueOf($L))", responseVarName, valueExpression)
        .build();
  }
}
