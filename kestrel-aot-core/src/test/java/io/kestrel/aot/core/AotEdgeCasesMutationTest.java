package io.kestrel.aot.core;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

/** Targeted compile-testing assertions covering AOT edge cases and error diagnostics. */
class AotEdgeCasesMutationTest {

  @Test
  void shouldGenerateOptionalPrimitiveQueryPathAndVoidResponseRoutes() {
    var controller =
        JavaFileObjects.forSourceString(
            "test.EdgeController",
            """
            package test;

            import java.util.Optional;
            import io.kestrel.KestrelRequest;
            import io.kestrel.KestrelResponse;
            import io.kestrel.ProblemDetail;
            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.PathParam;
            import io.kestrel.aot.annotations.Post;
            import io.kestrel.aot.annotations.QueryParam;
            import io.kestrel.aot.annotations.Text;

            @Path("/edge")
            public class EdgeController {

              @Get("/opt/{id}")
              @Text
              public Optional<String> getOptional(
                  @PathParam("id") int id,
                  @QueryParam("filter") Optional<String> filter,
                  KestrelRequest req) {
                return Optional.of(id + ":" + filter.orElse("all"));
              }

              @Post("/create")
              @Text
              public String createItem() {
                return "created";
              }

              @Get("/manual")
              public void manualResponse(KestrelResponse res) {
                res.status(202).send("manual");
              }

              @Get("/void")
              public void implicitNoContent() {}

              @Get("/problem")
              public ProblemDetail problem() {
                return ProblemDetail.badRequest("bad");
              }
            }
            """);

    Compilation compilation = javac().withProcessors(new KestrelAotProcessor()).compile(controller);
    assertThat(compilation).succeeded();
    var generated =
        assertThat(compilation)
            .generatedSourceFile("test.EdgeController_RouteProvider")
            .contentsAsUtf8String();
    generated.contains("kestrelResultOpt.isPresent()");
    generated.contains("res.notFound()");
    generated.contains("res.status(201)");
    generated.contains("res.noContent()");
    generated.contains("controller.manualResponse(res);\n    });");
    generated.contains("res.problem(");
    generated.contains("req.pathParam(\"id\", Integer.class)");
    generated.contains("req.queryParam(\"filter\", String.class)");
  }

  @Test
  void shouldRejectInvalidSingletonConstructorsAndNonStaticNestedBeans() {
    var privateCtor =
        JavaFileObjects.forSourceString(
            "test.PrivateCtorBean",
            """
            package test;

            import io.kestrel.aot.annotations.Singleton;

            @Singleton
            public class PrivateCtorBean {
              private PrivateCtorBean() {}
            }
            """);
    Compilation c1 = javac().withProcessors(new KestrelAotProcessor()).compile(privateCtor);
    assertThat(c1).failed();
    assertThat(c1).hadErrorContaining("accessible constructor");

    var privateInjectCtor =
        JavaFileObjects.forSourceString(
            "test.PrivateInjectBean",
            """
            package test;

            import io.kestrel.aot.annotations.Inject;
            import io.kestrel.aot.annotations.Singleton;

            @Singleton
            public class PrivateInjectBean {
              @Inject
              private PrivateInjectBean() {}
            }
            """);
    Compilation c2 = javac().withProcessors(new KestrelAotProcessor()).compile(privateInjectCtor);
    assertThat(c2).failed();
    assertThat(c2).hadErrorContaining("@Inject constructor must not be private");

    var nestedNonStatic =
        JavaFileObjects.forSourceString(
            "test.OuterHolder",
            """
            package test;

            import io.kestrel.aot.annotations.Singleton;

            public class OuterHolder {
              @Singleton
              public class InnerBean {}
            }
            """);
    Compilation c3 = javac().withProcessors(new KestrelAotProcessor()).compile(nestedNonStatic);
    assertThat(c3).failed();
    assertThat(c3).hadErrorContaining("nested class must be static");

    var abstractBean =
        JavaFileObjects.forSourceString(
            "test.AbstractBean",
            """
            package test;

            import io.kestrel.aot.annotations.Singleton;

            @Singleton
            public abstract class AbstractBean {}
            """);
    Compilation c4 = javac().withProcessors(new KestrelAotProcessor()).compile(abstractBean);
    assertThat(c4).failed();
    assertThat(c4).hadErrorContaining("concrete non-private class");
  }

  @Test
  void beanWiringPlanIsEmptyAndContextResolvesVarsUsingJavacElements() {
    var appClass = com.palantir.javapoet.CodeBlock.of("test.App");
    var emptyPlan =
        new BeanWiringPlan(false, appClass, false, java.util.List.of(), java.util.Map.of());
    assertThat(emptyPlan.isEmpty()).isTrue();

    var configOnlyPlan =
        new BeanWiringPlan(false, appClass, true, java.util.List.of(), java.util.Map.of());
    assertThat(configOnlyPlan.isEmpty()).isFalse();
    assertThat(configOnlyPlan.needsConfig()).isTrue();
    assertThat(BeanWiringPlan.empty().hasErrors()).isFalse();
    assertThat(
            new BeanWiringPlan(true, null, false, java.util.List.of(), java.util.Map.of())
                .hasErrors())
        .isTrue();
    assertThat(new CoreAotExtension().getKestrelAppElement()).isNull();
    assertThat(new RouteAnnotationExtension().contributeToApplication("b")).isEmpty();
    assertThat(new ExceptionHandlerAotExtension().contributeToApplication("b")).isEmpty();

    var proc = new KestrelAotProcessor();
    assertThat(proc.getSupportedAnnotationTypes()).contains("*");

    var inspector =
        new javax.annotation.processing.AbstractProcessor() {
          @Override
          public java.util.Set<String> getSupportedAnnotationTypes() {
            return java.util.Set.of("*");
          }

          @Override
          public javax.lang.model.SourceVersion getSupportedSourceVersion() {
            return javax.lang.model.SourceVersion.latestSupported();
          }

          @Override
          public boolean process(
              java.util.Set<? extends javax.lang.model.element.TypeElement> annotations,
              javax.annotation.processing.RoundEnvironment roundEnv) {
            if (roundEnv.processingOver()) {
              return false;
            }
            var mapped = processingEnv.getElementUtils().getTypeElement("test.MappedBean");
            var beanOnlyPlan =
                new BeanWiringPlan(
                    false,
                    appClass,
                    false,
                    java.util.List.of(
                        new BeanWiringPlan.WiredBean(
                            "b0",
                            com.palantir.javapoet.ClassName.OBJECT,
                            mapped.asType(),
                            java.util.List.of(),
                            BeanWiringPlan.LifecycleKind.NONE,
                            java.util.List.of(),
                            appClass)),
                    java.util.Map.of());
            assertThat(beanOnlyPlan.isEmpty()).isFalse();
            assertThat(beanOnlyPlan.needsConfig()).isFalse();
            assertThat(beanOnlyPlan.hasErrors()).isFalse();

            var planWithConfig =
                new BeanWiringPlan(
                    false,
                    appClass,
                    true,
                    java.util.List.of(),
                    java.util.Map.of("test.MappedBean", "mappedBean"));
            var testCtx = planWithConfig.context(true);
            assertThat(testCtx.configVar()).isEqualTo(BeanWiringPlan.STARTUP_CONFIG_VAR);
            assertThat(testCtx.isTestMode()).isTrue();
            assertThat(testCtx.controllersFilterVar()).isEqualTo(BeanWiringPlan.CONTROLLERS_VAR);

            var prodCtx =
                new BeanWiringPlan(false, appClass, false, java.util.List.of(), java.util.Map.of())
                    .context(false);
            assertThat(prodCtx.configVar()).isNull();
            assertThat(prodCtx.isTestMode()).isFalse();
            assertThat(prodCtx.controllersFilterVar()).isNull();
            assertThat(testCtx.resolve(mapped).toString()).isEqualTo("mappedBean");

            proc.init(processingEnv);
            assertThat(proc.process(java.util.Set.of(), roundEnv)).isFalse();
            return false;
          }
        };
    var mappedSrc =
        JavaFileObjects.forSourceString(
            "test.MappedBean", "package test; public class MappedBean {}");
    assertThat(javac().withProcessors(inspector).compile(mappedSrc)).succeeded();
  }

  @Test
  void shouldHandleMultipleConstructorsAndInvalidBeanFactoryMethods() {
    var multiCtor =
        JavaFileObjects.forSourceString(
            "test.MultiCtorBean",
            """
            package test;

            import io.kestrel.aot.annotations.Singleton;

            @Singleton
            public class MultiCtorBean {
              public MultiCtorBean(String a) {}
              public MultiCtorBean(int b) {}
            }
            """);
    Compilation c1 = javac().withProcessors(new KestrelAotProcessor()).compile(multiCtor);
    assertThat(c1).failed();

    var fallbackNoArg =
        JavaFileObjects.forSourceString(
            "test.NoArgFallbackBean",
            """
            package test;

            import io.kestrel.aot.annotations.Inject;
            import io.kestrel.aot.annotations.Singleton;

            @Singleton
            public class NoArgFallbackBean {
              @Inject
              public NoArgFallbackBean() {}
              public NoArgFallbackBean(String ignored) {}
            }
            """);
    Compilation c2 = javac().withProcessors(new KestrelAotProcessor()).compile(fallbackNoArg);
    assertThat(c2).succeeded();

    var voidFactory =
        JavaFileObjects.forSourceString(
            "test.VoidFactory",
            """
            package test;

            import io.kestrel.aot.annotations.Bean;
            import io.kestrel.aot.annotations.Factory;

            @Factory
            public class VoidFactory {
              @Bean
              public void brokenBean() {}
            }
            """);
    Compilation c3 = javac().withProcessors(new KestrelAotProcessor()).compile(voidFactory);
    assertThat(c3).failed();
  }

  @Test
  void shouldGenerateOverrideKeysAndLifecycleRegistrationForInterfaceBeans() {
    var app =
        JavaFileObjects.forSourceString(
            "test.LifecycleApp",
            """
            package test;

            import io.kestrel.LifecycleComponent;
            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Singleton;
            import io.kestrel.aot.annotations.Text;

            @Kestrel
            public class LifecycleApp {
              public interface GreetingService {}

              @Singleton
              public static class CloseableGreeting implements GreetingService, AutoCloseable {
                @Override
                public void close() {}
              }

              @Singleton
              public static class CustomLifecycle implements LifecycleComponent {
                @Override
                public void start() {}

                @Override
                public void stop(java.time.Duration timeout) {}
              }

              @Path("/hi")
              public static class HiController {
                public HiController(GreetingService s, CustomLifecycle c) {}
                @Get
                @Text
                public String hi() { return "hi"; }
              }
            }
            """);
    Compilation compilation = javac().withProcessors(new KestrelAotProcessor()).compile(app);
    assertThat(compilation).succeeded();
    var generated =
        assertThat(compilation)
            .generatedSourceFile("test.LifecycleApp_AotApplication")
            .contentsAsUtf8String();
    generated.contains("GreetingService.class");
    generated.contains("CloseableGreeting.class");
    generated.contains("LifecycleComponent.fromCloseable(");
    generated.contains("builder.addComponent(");
  }

  @Test
  void shouldRejectMultipleInjectConstructorsPrivateNestedAndDuplicateKestrelApps() {
    var ext = new BeanWiringExtension();
    assertThat(ext.hasDefinitions()).isFalse();
    assertThat(ext.hasErrors()).isFalse();

    var multiInject =
        JavaFileObjects.forSourceString(
            "test.MultiInjectBean",
            """
            package test;

            import io.kestrel.aot.annotations.Inject;
            import io.kestrel.aot.annotations.Singleton;

            @Singleton
            public class MultiInjectBean {
              @Inject
              public MultiInjectBean(String a) {}
              @Inject
              public MultiInjectBean(int b) {}
            }
            """);
    assertThat(javac().withProcessors(new KestrelAotProcessor()).compile(multiInject)).failed();

    var privateNested =
        JavaFileObjects.forSourceString(
            "test.PrivateNestedHolder",
            """
            package test;

            import io.kestrel.aot.annotations.Singleton;

            public class PrivateNestedHolder {
              @Singleton
              private static class SecretBean {}
            }
            """);
    assertThat(javac().withProcessors(new KestrelAotProcessor()).compile(privateNested)).failed();

    var appOne =
        JavaFileObjects.forSourceString(
            "test.AppOne",
            "package test; import io.kestrel.aot.annotations.Kestrel; @Kestrel public class AppOne {}");
    var appTwo =
        JavaFileObjects.forSourceString(
            "test.AppTwo",
            "package test; import io.kestrel.aot.annotations.Kestrel; @Kestrel public class AppTwo {}");
    assertThat(javac().withProcessors(new KestrelAotProcessor()).compile(appOne, appTwo)).failed();
  }
}
