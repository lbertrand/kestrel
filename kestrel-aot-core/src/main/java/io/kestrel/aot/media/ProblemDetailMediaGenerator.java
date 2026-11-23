package io.kestrel.aot.media;

import java.util.List;
import java.util.Optional;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.type.TypeMirror;

import io.kestrel.aot.api.MediaGenerator;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;

/**
 * Compile-time {@link MediaGenerator} for RFC 9457 {@code io.kestrel.ProblemDetail} payloads using
 * {@code ProblemDetail.codec()} ({@code application/problem+json}).
 */
@AutoService(MediaGenerator.class)
public class ProblemDetailMediaGenerator implements MediaGenerator {

  private static final ClassName PROBLEM_DETAIL = ClassName.get("io.kestrel", "ProblemDetail");

  @Override
  public void init(ProcessingEnvironment env) {}

  @Override
  public boolean supports(TypeMirror type, List<? extends AnnotationMirror> annotations) {
    return type != null && "io.kestrel.ProblemDetail".equals(type.toString());
  }

  @Override
  public Optional<FieldSpec> generateStaticField(String suggestedFieldName, TypeMirror type) {
    return Optional.empty();
  }

  @Override
  public CodeBlock generateRead(String fieldName, String requestVarName, TypeMirror targetType) {
    return CodeBlock.of("$L.body($T.codec())", requestVarName, PROBLEM_DETAIL);
  }

  @Override
  public CodeBlock generateWrite(
      String fieldName, String responseVarName, CodeBlock valueExpression) {
    return CodeBlock.builder()
        .addStatement("$L.send($L, $T.codec())", responseVarName, valueExpression, PROBLEM_DETAIL)
        .build();
  }
}
