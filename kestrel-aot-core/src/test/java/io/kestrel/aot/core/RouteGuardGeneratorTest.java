package io.kestrel.aot.core;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static org.assertj.core.api.Assertions.assertThat;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.tools.JavaFileObject;

import io.kestrel.aot.api.RouteGuardGenerator;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.Compiler;
import com.google.testing.compile.JavaFileObjects;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.TypeSpec;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

public class RouteGuardGeneratorTest {

  @Target(ElementType.METHOD)
  @Retention(RetentionPolicy.SOURCE)
  public @interface GuardedWithHelper {}

  @Target(ElementType.METHOD)
  @Retention(RetentionPolicy.SOURCE)
  public @interface GuardedHoistedField {}

  public static final class TestToken {}

  public static class TestRouteGuardGenerator implements RouteGuardGenerator {
    private @Nullable ProcessingEnvironment env;

    @Override
    public void init(ProcessingEnvironment processingEnv) {
      this.env = processingEnv;
    }

    @Override
    public Set<TypeElement> requiredBeans(TypeElement controller, List<ExecutableElement> methods) {
      boolean needed =
          methods.stream().anyMatch(m -> m.getAnnotation(GuardedWithHelper.class) != null);
      if (!needed) {
        return Set.of();
      }
      TypeElement helper =
          Objects.requireNonNull(env).getElementUtils().getTypeElement("com.example.GuardHelper");
      return helper != null ? Set.of(helper) : Set.of();
    }

    @Override
    public Optional<CodeBlock> generateRouteGuard(
        TypeElement controller,
        ExecutableElement method,
        TypeSpec.Builder providerBuilder,
        Map<String, String> collaboratorFields) {
      if (method.getAnnotation(GuardedWithHelper.class) == null) {
        return Optional.empty();
      }
      String field = collaboratorFields.get("com.example.GuardHelper");
      return Optional.of(CodeBlock.of("$L.check(req);\n", field));
    }

    @Override
    public Optional<CodeBlock> generateParameterBinding(
        VariableElement param, String argName, TypeSpec.Builder providerBuilder) {
      if (TestToken.class.getCanonicalName().equals(param.asType().toString())) {
        return Optional.of(CodeBlock.of("var $L = new $T();\n", argName, TestToken.class));
      }
      return Optional.empty();
    }

    @Override
    public Optional<java.util.function.UnaryOperator<CodeBlock>> generateRouteWrapper(
        TypeElement controller,
        ExecutableElement method,
        io.kestrel.aot.api.RouteWrapperContext context) {
      if (method.getAnnotation(GuardedHoistedField.class) != null) {
        context
            .providerBuilder()
            .addField(
                com.palantir.javapoet.FieldSpec.builder(
                        String.class,
                        "hoistedGuard",
                        javax.lang.model.element.Modifier.PRIVATE,
                        javax.lang.model.element.Modifier.FINAL)
                    .build());
        context.constructorBuilder().addStatement("this.hoistedGuard = $S", "ready");
        return Optional.of(
            inner ->
                CodeBlock.builder()
                    .addStatement("$T.requireNonNull(this.hoistedGuard)", Objects.class)
                    .addStatement("var $L = $L", context.innerReqVar(), context.outerReqVar())
                    .addStatement("var $L = $L", context.innerResVar(), context.outerResVar())
                    .add(inner)
                    .build());
      }
      return Optional.empty();
    }
  }

  @Test
  void wiresGuardCollaboratorBeansAndCustomParameterBindings() {
    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.GuardedApp",
            """
            package com.example;

            import io.kestrel.aot.annotations.Kestrel;

            @Kestrel
            public class GuardedApp {}
            """);
    JavaFileObject helper =
        JavaFileObjects.forSourceString(
            "com.example.GuardHelper",
            """
            package com.example;

            import io.kestrel.KestrelRequest;
            import io.kestrel.aot.annotations.Singleton;

            @Singleton
            public class GuardHelper {
              public void check(KestrelRequest req) {}
            }
            """);
    JavaFileObject controller =
        JavaFileObjects.forSourceString(
            "com.example.GuardedController",
            """
            package com.example;

            import io.kestrel.aot.core.RouteGuardGeneratorTest.GuardedWithHelper;
            import io.kestrel.aot.core.RouteGuardGeneratorTest.TestToken;
            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Text;

            @Path("/guarded")
            public class GuardedController {
              @Get
              @Text
              @GuardedWithHelper
              public String hello(TestToken token) {
                return "ok";
              }
            }
            """);

    Compilation compilation =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(app, helper, controller);

    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("com.example.GuardedController_RouteProvider")
        .contentsAsUtf8String()
        .contains("guardBean0.check(req);");
    assertThat(compilation)
        .generatedSourceFile("com.example.GuardedController_RouteProvider")
        .contentsAsUtf8String()
        .contains("var kestrelParam_token = new");
    assertThat(compilation)
        .generatedSourceFile("com.example.GuardedApp_AotApplication")
        .contentsAsUtf8String()
        .contains("new GuardedController_RouteProvider(");
  }

  @Test
  void defaultSpiMethodsReturnEmpty() {
    RouteGuardGenerator noop = new RouteGuardGenerator() {};
    var runner =
        new javax.annotation.processing.AbstractProcessor() {
          @Override
          public Set<String> getSupportedAnnotationTypes() {
            return Set.of("*");
          }

          @Override
          public javax.lang.model.SourceVersion getSupportedSourceVersion() {
            return javax.lang.model.SourceVersion.latestSupported();
          }

          @Override
          public boolean process(
              Set<? extends TypeElement> annotations,
              javax.annotation.processing.RoundEnvironment roundEnv) {
            if (roundEnv.processingOver()) {
              return false;
            }
            TypeElement type = processingEnv.getElementUtils().getTypeElement("com.example.Sample");
            ExecutableElement method =
                javax.lang.model.util.ElementFilter.methodsIn(type.getEnclosedElements())
                    .getFirst();
            VariableElement param = method.getParameters().getFirst();
            noop.init(processingEnv);
            assertThat(noop.requiredBeans(type, List.of(method))).isEmpty();
            assertThat(
                    noop.generateRouteGuard(type, method, TypeSpec.classBuilder("Dummy"), Map.of()))
                .isEmpty();
            assertThat(noop.generateParameterBinding(param, "x", TypeSpec.classBuilder("Dummy")))
                .isEmpty();
            return false;
          }
        };
    JavaFileObject sample =
        JavaFileObjects.forSourceString(
            "com.example.Sample",
            "package com.example; public class Sample { public void run(String arg) {} }");
    assertThat(Compiler.javac().withProcessors(runner).compile(sample)).succeeded();
  }

  @Test
  void hoistsFinalFieldInitializersIntoBothNoArgAndPrimaryConstructors() {
    JavaFileObject routes =
        JavaFileObjects.forSourceString(
            "com.example.HoistedRoutes",
            """
            package com.example;

            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Text;
            import io.kestrel.aot.core.RouteGuardGeneratorTest.GuardedHoistedField;

            @Path("/hoisted")
            public final class HoistedRoutes {
              @Get
              @Text
              @GuardedHoistedField
              public String ok() {
                return "ok";
              }
            }
            """);

    Compilation compilation =
        Compiler.javac()
            .withProcessors(new io.kestrel.aot.core.KestrelAotProcessor())
            .compile(routes);
    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("com.example.HoistedRoutes_RouteProvider")
        .contentsAsUtf8String()
        .contains("private final String hoistedGuard;");
    assertThat(compilation)
        .generatedSourceFile("com.example.HoistedRoutes_RouteProvider")
        .contentsAsUtf8String()
        .contains("this.hoistedGuard = \"ready\";");
  }
}
