package io.kestrel.aot.core;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import javax.tools.JavaFileObject;
import javax.tools.StandardLocation;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.Compiler;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

class Phase47AotCoreHardeningTest {

  private static Compilation compile(JavaFileObject... sources) {
    return Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(sources);
  }

  @Test
  void parameterLocalsDoNotCollideWithReqResResponseOrResultOpt() {
    JavaFileObject controller =
        JavaFileObjects.forSourceString(
            "com.example.CollisionRoutes",
            """
            package com.example;

            import io.kestrel.KestrelResponse;
            import io.kestrel.aot.annotations.CacheControl;
            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.HeaderParam;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.QueryParam;
            import io.kestrel.aot.annotations.Text;

            @Path("/collide")
            public final class CollisionRoutes {

              @Get("/params")
              @Text
              @CacheControl(isPublic = true, maxAge = "PT1M")
              public String params(
                  @QueryParam("req") String req,
                  @QueryParam("res") String res,
                  @HeaderParam("X-Result") String resultOpt,
                  KestrelResponse response) {
                return req + ":" + res + ":" + resultOpt;
              }
            }
            """);

    Compilation compilation = compile(controller);
    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("com.example.CollisionRoutes_RouteProvider")
        .contentsAsUtf8String()
        .contains("kestrelParam_req");
  }

  @Test
  void parameterizedClassPathExpandsCompressAndEtagToPerRouteMatchersWithGlobalFallback() {
    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.App",
            """
            package com.example;

            import io.kestrel.aot.annotations.Compress;
            import io.kestrel.aot.annotations.Kestrel;

            @Kestrel
            @Compress(minBytes = 512)
            public class App {}
            """);

    JavaFileObject controller =
        JavaFileObjects.forSourceString(
            "com.example.TenantRoutes",
            """
            package com.example;

            import io.kestrel.aot.annotations.CacheControl;
            import io.kestrel.aot.annotations.Compress;
            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.PathParam;
            import io.kestrel.aot.annotations.Text;

            @Path("/tenants/{id}")
            @Compress(minBytes = 256)
            @CacheControl(isPublic = true, maxAge = "PT1M", etag = true)
            public final class TenantRoutes {

              @Get("/items")
              @Text
              public String items(@PathParam("id") String id) {
                return id;
              }
            }
            """);

    JavaFileObject plainController =
        JavaFileObjects.forSourceString(
            "com.example.HealthRoutes",
            """
            package com.example;

            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Text;

            public final class HealthRoutes {
              @Get("/health")
              @Text
              public String health() {
                return "ok";
              }
            }
            """);

    Compilation compilation = compile(app, controller, plainController);
    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("com.example.App_AotApplication")
        .contentsAsUtf8String()
        .contains(".forRoute(\"GET\", \"/tenants/{id}/items\")");
    assertThat(compilation)
        .generatedSourceFile("com.example.App_AotApplication")
        .contentsAsUtf8String()
        .contains(".forRoute(\"GET\", \"/health\").minResponseBytes(512)");
  }

  @Test
  void skipsCacheControlOnProblemDetailAndVoidWithKestrelResponse() {
    JavaFileObject controller =
        JavaFileObjects.forSourceString(
            "com.example.CacheSkipRoutes",
            """
            package com.example;

            import io.kestrel.KestrelResponse;
            import io.kestrel.aot.annotations.CacheControl;
            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Text;
            import io.kestrel.ProblemDetail;
            import java.util.Optional;

            @Path("/skip")
            public final class CacheSkipRoutes {

              @Get("/problem")
              @CacheControl(isPublic = true, maxAge = "PT5M")
              public ProblemDetail problem() {
                return ProblemDetail.of(400, "Bad", null);
              }

              @Get("/opt-problem")
              @CacheControl(isPublic = true, maxAge = "PT5M")
              public Optional<ProblemDetail> optProblem() {
                return Optional.empty();
              }

              @Get("/void")
              @Text
              @CacheControl(isPublic = true, maxAge = "PT5M")
              public void handle(KestrelResponse res) {
                res.status(200).send("ok");
              }
            }
            """);

    Compilation compilation = compile(controller);
    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("com.example.CacheSkipRoutes_RouteProvider")
        .contentsAsUtf8String()
        .doesNotContain("HttpHeaderNames.CACHE_CONTROL");
  }

  @Test
  void overloadedBeanMethodsInFactoryWireByDistinctSignature() {
    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.OverloadedApp",
            """
            package com.example;

            import io.kestrel.aot.annotations.Bean;
            import io.kestrel.aot.annotations.Factory;
            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.aot.annotations.Named;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Text;

            @Kestrel
            public final class OverloadedApp {
              @Factory
              public static final class MyFactory {
                @Bean
                @Named("alpha")
                public String build() {
                  return "alpha";
                }

                @Bean
                @Named("beta")
                public String build(@Named("alpha") String prefix) {
                  return prefix + "-beta";
                }
              }

              @Path("/overload")
              public static final class MyRoutes {
                private final String beta;

                public MyRoutes(@Named("beta") String beta) {
                  this.beta = beta;
                }

                @Get
                @Text
                public String value() {
                  return beta;
                }
              }
            }
            """);

    Compilation compilation = compile(app);
    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("com.example.OverloadedApp_AotApplication")
        .contentsAsUtf8String()
        .contains(".build()");
    assertThat(compilation)
        .generatedSourceFile("com.example.OverloadedApp_AotApplication")
        .contentsAsUtf8String()
        .contains(".build(bean1)");
  }

  @Test
  void unnamedPackageAppAndControllerEmitServiceFilesWithoutLeadingDot() throws Exception {
    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "RootApp",
            """
            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Text;

            @Kestrel
            @Path("/root")
            public final class RootApp {
              @Get
              @Text
              public String ping() {
                return "pong";
              }
            }
            """);

    Compilation compilation = compile(app);
    assertThat(compilation).succeeded();
    Optional<JavaFileObject> appService =
        compilation.generatedFile(
            StandardLocation.CLASS_OUTPUT, "", "META-INF/services/io.kestrel.KestrelApplication");
    assertThat(appService).isPresent();
    String content =
        new String(appService.get().openInputStream().readAllBytes(), StandardCharsets.UTF_8);
    assertThat(content.trim()).isEqualTo("RootApp_AotApplication");
  }

  @Test
  void extensionsReportHasErrorsOnInvalidInputs() {
    JavaFileObject badConfig =
        JavaFileObjects.forSourceString(
            "com.example.BadConfig",
            """
            package com.example;

            import io.kestrel.aot.annotations.ConfigPrefix;
            import io.kestrel.aot.annotations.DefaultValue;

            @ConfigPrefix("bad")
            public record BadConfig(@DefaultValue("not-an-int") int port) {}
            """);
    Compilation configComp = compile(badConfig);
    assertThat(configComp).failed();

    JavaFileObject badRoute =
        JavaFileObjects.forSourceString(
            "com.example.BadRoutes",
            """
            package com.example;

            import io.kestrel.aot.annotations.Body;
            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Path;

            @Path("/bad")
            public final class BadRoutes {
              @Get("/a")
              public String getWithBody(@Body String body) {
                return body;
              }
            }
            """);
    Compilation routeComp = compile(badRoute);
    assertThat(routeComp).failed();
    assertThat(
            List.of(
                new ConfigPrefixAotExtension().hasErrors(),
                new BoundaryValidationAotExtension().hasErrors(),
                new RouteAnnotationExtension().hasErrors()))
        .containsOnly(false);
  }

  @Test
  void voidResponseRouteWithCacheControlEtagFalseEmitsNonBufferingConditionalFilter() {
    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.VoidCacheApp",
            """
            package com.example;

            import io.kestrel.KestrelResponse;
            import io.kestrel.aot.annotations.CacheControl;
            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Text;

            @Kestrel
            @Path("/voidcache")
            public final class VoidCacheApp {
              @Get
              @Text
              @CacheControl(isPublic = true, maxAge = "PT5M")
              public void handle(KestrelResponse res) {
                res.status(200).send("ok");
              }
            }
            """);

    Compilation compilation = compile(app);
    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("com.example.VoidCacheApp_AotApplication")
        .contentsAsUtf8String()
        .contains("ConditionalGetFilter.builder().etag(false).forRoute(\"GET\", \"/voidcache\")");
    assertThat(compilation)
        .generatedSourceFile("com.example.VoidCacheApp_RouteProvider")
        .contentsAsUtf8String()
        .doesNotContain("HttpHeaderNames.CACHE_CONTROL");
  }
}
