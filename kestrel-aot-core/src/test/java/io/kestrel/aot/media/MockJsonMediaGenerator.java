package io.kestrel.aot.media;

import java.util.List;
import java.util.Optional;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.type.TypeMirror;

import io.kestrel.aot.api.MediaGenerator;

import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;

public class MockJsonMediaGenerator implements MediaGenerator {
  @Override
  public void init(ProcessingEnvironment env) {}

  @Override
  public boolean supports(TypeMirror type, List<? extends AnnotationMirror> annotations) {
    for (AnnotationMirror ann : annotations) {
      if (ann.getAnnotationType().toString().endsWith(".Json")) {
        return true;
      }
    }
    return false;
  }

  @Override
  public Optional<FieldSpec> generateStaticField(String suggestedFieldName, TypeMirror type) {
    return Optional.empty();
  }

  @Override
  public CodeBlock generateRead(String fieldName, String requestVarName, TypeMirror targetType) {
    return CodeBlock.of("$L.body(in -> ($T) null)", requestVarName, targetType);
  }

  @Override
  public CodeBlock generateWrite(
      String fieldName, String responseVarName, CodeBlock valueExpression) {
    return CodeBlock.of("$L.send(String.valueOf($L));", responseVarName, valueExpression);
  }
}
