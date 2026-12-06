package io.kestrel.aot.support;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeKind;
import javax.tools.JavaFileObject;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.Compiler;
import com.google.testing.compile.JavaFileObjects;
import com.palantir.javapoet.CodeBlock;
import org.junit.jupiter.api.Test;

class AnnotationMirrorsAndElementSupportTest {

  @Test
  void exercisesAnnotationMirrorsElementSupportAndMediaSupport() {
    JavaFileObject source =
        JavaFileObjects.forSourceString(
            "com.example.SupportTarget",
            """
            package com.example;

            import io.kestrel.aot.annotations.MediaMarker;
            import io.kestrel.aot.annotations.Text;
            import java.lang.annotation.Repeatable;
            import java.lang.annotation.Retention;
            import java.lang.annotation.RetentionPolicy;
            import java.util.Optional;

            public class SupportTarget {

              @Repeatable(Tags.class)
              @Retention(RetentionPolicy.SOURCE)
              public @interface Tag {
                String value();
                int count() default 3;
                long timeout() default 42L;
                boolean enabled() default true;
              }

              @Retention(RetentionPolicy.SOURCE)
              public @interface Tags {
                Tag[] value();
              }

              @Tag("alpha")
              @Tag("beta")
              public static class Nested {
                @Text
                public void ping(String a, Optional<String> b, Optional rawOpt) {}
              }
            }
            """);

    AtomicBoolean ran = new AtomicBoolean(false);
    AbstractProcessor verifier =
        new AbstractProcessor() {
          @Override
          public Set<String> getSupportedAnnotationTypes() {
            return Set.of("*");
          }

          @Override
          public SourceVersion getSupportedSourceVersion() {
            return SourceVersion.latestSupported();
          }

          @Override
          public boolean process(
              Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
            if (roundEnv.processingOver() || ran.getAndSet(true)) {
              return false;
            }
            var elements = processingEnv.getElementUtils();
            var types = processingEnv.getTypeUtils();
            TypeElement outer = elements.getTypeElement("com.example.SupportTarget");
            TypeElement nested = elements.getTypeElement("com.example.SupportTarget.Nested");

            assertThat(ElementSupport.enclosingSafeName(nested, "_Suffix"))
                .isEqualTo("SupportTarget_Nested_Suffix");
            assertThat(ElementSupport.enclosingSafeName(outer, "_Suffix"))
                .isEqualTo("SupportTarget_Suffix");
            assertThat(ElementSupport.generatedAnnotation().toString())
                .contains("javax.annotation.processing.Generated")
                .contains("io.kestrel.aot");

            ExecutableElement ping =
                nested.getEnclosedElements().stream()
                    .filter(e -> e.getKind() == ElementKind.METHOD)
                    .map(ExecutableElement.class::cast)
                    .findFirst()
                    .orElseThrow();

            assertThat(ElementSupport.methodSignatureKey(ping, types))
                .isEqualTo(
                    "com.example.SupportTarget.Nested#ping("
                        + "java.lang.String,java.util.Optional,java.util.Optional)");

            var optParam = ping.getParameters().get(1).asType();
            var rawOptParam = ping.getParameters().get(2).asType();
            assertThat(ElementSupport.isOptional(optParam)).isTrue();
            assertThat(ElementSupport.isRawOptional(optParam)).isFalse();
            assertThat(ElementSupport.unwrapOptional(optParam).toString())
                .isEqualTo("java.lang.String");
            assertThat(ElementSupport.isOptional(rawOptParam)).isFalse();
            assertThat(ElementSupport.isRawOptional(rawOptParam)).isTrue();
            assertThat(ElementSupport.unwrapOptional(rawOptParam)).isSameAs(rawOptParam);
            assertThat(ElementSupport.isType(ping.getReturnType(), "java.lang.Void")).isFalse();
            assertThat(ping.getReturnType().getKind()).isEqualTo(TypeKind.VOID);

            String tagFqn = "com.example.SupportTarget.Tag";
            String tagsFqn = "com.example.SupportTarget.Tags";
            assertThat(AnnotationMirrors.hasAnnotation(nested, tagsFqn)).isTrue();
            assertThat(AnnotationMirrors.hasAnnotation(nested, tagFqn)).isFalse();
            assertThat(AnnotationMirrors.hasAnyAnnotation(nested, "foo.Bar", tagsFqn)).isTrue();
            assertThat(AnnotationMirrors.hasAnyAnnotation(nested, "foo.Bar")).isFalse();

            List<AnnotationMirror> mirrors =
                AnnotationMirrors.extractRepeatableMirrors(nested, tagFqn, tagsFqn);
            assertThat(mirrors).hasSize(2);
            Map<String, AnnotationValue> vals =
                AnnotationMirrors.readValuesWithDefaults(mirrors.getFirst(), elements);
            assertThat(AnnotationMirrors.readString(vals, "value", null)).isEqualTo("alpha");
            assertThat(AnnotationMirrors.readString(vals, "missing", "fallback"))
                .isEqualTo("fallback");
            assertThat(AnnotationMirrors.readInt(vals, "count", -1)).isEqualTo(3);
            assertThat(AnnotationMirrors.readInt(vals, "missing", -1)).isEqualTo(-1);
            assertThat(AnnotationMirrors.readLong(vals, "timeout", -1L)).isEqualTo(42L);
            assertThat(AnnotationMirrors.readLong(vals, "missing", -1L)).isEqualTo(-1L);
            assertThat(AnnotationMirrors.readBoolean(vals, "enabled", false)).isTrue();
            assertThat(AnnotationMirrors.readBoolean(vals, "missing", false)).isFalse();

            AnnotationMirror textMirror =
                AnnotationMirrors.findMirror(ping, "io.kestrel.aot.annotations.Text");
            assertThat(textMirror).isNotNull();
            assertThat(
                    AnnotationMirrors.isMetaAnnotatedWith(
                        textMirror, "io.kestrel.aot.annotations.MediaMarker"))
                .isTrue();

            assertThat(MediaSupport.loadMediaGenerators(processingEnv)).isNotEmpty();
            assertThat(MediaSupport.isJsonAnnotated(nested.asType())).isFalse();
            assertThat(MediaSupport.isJsonAnnotated(ping.getReturnType())).isFalse();

            var hoister = new MediaSupport.JsonCodecHoister("codec_");
            assertThat(hoister.acquireVar(nested.asType())).isEqualTo("codec_0");
            assertThat(hoister.acquireVar(nested.asType())).isEqualTo("codec_0");
            assertThat(hoister.acquireVar(outer.asType())).isEqualTo("codec_1");
            CodeBlock.Builder block = CodeBlock.builder();
            hoister.emitDeclarations(block);
            assertThat(block.build().toString())
                .contains("JsonCodec<com.example.SupportTarget.Nested> codec_0")
                .contains("JsonCodec<com.example.SupportTarget> codec_1");

            return false;
          }
        };

    Compilation compilation = Compiler.javac().withProcessors(verifier).compile(source);
    assertThat(compilation).succeeded();
    assertThat(ran).isTrue();
  }
}
