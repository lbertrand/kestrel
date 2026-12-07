package io.kestrel.aot.features.ratelimit;

import static com.google.testing.compile.CompilationSubject.assertThat;

import javax.tools.JavaFileObject;

import io.kestrel.aot.core.KestrelAotProcessor;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.Compiler;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

class RateLimitAotTest {

  @Test
  void generatesRateLimiterFieldsGuardsAndExceptionMapper() {
    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.App",
            """
            package com.example;

            import io.kestrel.aot.annotations.Kestrel;

            @Kestrel
            public class App {}
            """);

    JavaFileObject controller =
        JavaFileObjects.forSourceString(
            "com.example.ApiRoutes",
            """
            package com.example;

            import io.kestrel.aot.annotations.Delete;
            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Patch;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Post;
            import io.kestrel.aot.annotations.Put;
            import io.kestrel.aot.annotations.Text;
            import io.kestrel.aot.ratelimit.RateLimit;

            @Path("/api")
            @RateLimit(requests = 100, per = "PT1M")
            public final class ApiRoutes {

              @Get("/default")
              @Text
              public String defaultLimited() {
                return "ok";
              }

              @Post("/default2")
              @Text
              public String defaultLimitedTwo() {
                return "ok2";
              }

              @Get("/strict")
              @Text
              @RateLimit(requests = 5, per = "PT10S", key = RateLimit.Key.HEADER, header = "X-Api-Key", burst = 10)
              public String headerLimited() {
                return "strict";
              }

              @Get("/user")
              @Text
              @RateLimit(requests = 20, per = "PT30S", key = RateLimit.Key.PRINCIPAL)
              public String principalLimited() {
                return "user";
              }

              @Put("/put")
              @Text
              @RateLimit(requests = 5, per = "PT5S")
              public String putLimited() {
                return "put";
              }

              @Delete("/del")
              @Text
              @RateLimit(requests = 5, per = "PT5S")
              public String deleteLimited() {
                return "del";
              }

              @Patch("/patch")
              @Text
              @RateLimit(requests = 5, per = "PT5S")
              public String patchLimited() {
                return "patch";
              }
            }
            """);

    Compilation compilation =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(app, controller);
    assertThat(compilation).succeeded();

    var providerSource =
        assertThat(compilation)
            .generatedSourceFile("com.example.ApiRoutes_RouteProvider")
            .contentsAsUtf8String();
    providerSource.contains(
        "RateLimiter.builder().permits(100).period(Duration.ofSeconds(60L)).key(RateLimitKey.IP).build()");
    providerSource.contains(
        "RateLimiter.builder().permits(5).period(Duration.ofSeconds(10L)).burst(10).keyHeader(\"X-Api-Key\").build()");
    providerSource.contains(
        "RateLimiter.builder().permits(20).period(Duration.ofSeconds(30L)).key(RateLimitKey.PRINCIPAL).build()");
    providerSource.contains("this.kestrelRateLimiter_class.enforceOrThrow(req, res);");

    assertThat(compilation)
        .generatedSourceFile("com.example.App_AotApplication")
        .contentsAsUtf8String()
        .contains("builder.exceptionMapper(RateLimiter.exceptionMapper());");
  }

  @Test
  void rejectsInvalidRateLimitPlacementAndAttributes() {
    JavaFileObject badType =
        JavaFileObjects.forSourceString(
            "com.example.NotAController",
            """
            package com.example;

            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.ratelimit.RateLimit;

            @RateLimit(requests = 10, per = "PT1M")
            public class NotAController {
              @Get("/x")
              @RateLimit(requests = 10, per = "PT1M")
              public String x() {
                return "x";
              }
            }
            """);
    JavaFileObject badInterface =
        JavaFileObjects.forSourceString(
            "com.example.RateLimitedInterface",
            """
            package com.example;

            import io.kestrel.aot.ratelimit.RateLimit;

            @RateLimit(requests = 10, per = "PT1M")
            public interface RateLimitedInterface {}
            """);
    assertThat(
            Compiler.javac()
                .withProcessors(new KestrelAotProcessor())
                .compile(badType, badInterface))
        .failed();

    JavaFileObject badRoutes =
        JavaFileObjects.forSourceString(
            "com.example.BadRoutes",
            """
            package com.example;

            import io.kestrel.aot.annotations.Delete;
            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Patch;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Post;
            import io.kestrel.aot.annotations.Put;
            import io.kestrel.aot.annotations.Text;
            import io.kestrel.aot.ratelimit.RateLimit;

            @Path("/bad")
            public class BadRoutes {

              @RateLimit(requests = 10, per = "PT1M")
              public void notARoute() {}

              @Get("/a")
              @Text
              @RateLimit(requests = 0, per = "PT1M", burst = -1)
              public String zeroRequests() {
                return "a";
              }

              @Get("/b")
              @Text
              @RateLimit(requests = 1, per = "PT0S", key = RateLimit.Key.HEADER, header = " ")
              public String badDurationAndHeader() {
                return "b";
              }

              @Get("/c")
              @Text
              @RateLimit(requests = 1, per = "not-iso")
              private String privateRoute() {
                return "c";
              }

              @Get("/d")
              @Text
              @RateLimit(requests = 1, per = "-PT1S")
              public static String staticRoute() {
                return "d";
              }

              @Get("/e")
              @Text
              @RateLimit(requests = 1, per = " ")
              public String emptyPer() {
                return "e";
              }
            }
            """);

    Compilation bad = Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(badRoutes);
    assertThat(bad).failed();
    assertThat(bad).hadErrorContaining("requires a route annotation inside a @Path class");
    assertThat(bad).hadErrorContaining("requests must be >= 1");
    assertThat(bad).hadErrorContaining("burst must be >= 0");
    assertThat(bad).hadErrorContaining("positive ISO-8601 duration");
    assertThat(bad).hadErrorContaining("requires a non-blank header name");
    assertThat(bad).hadErrorContaining("must not be private or static");
  }

  @Test
  void skipsExceptionMapperWhenNoRateLimitAnnotationsPresent() {
    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.PlainApp",
            """
            package com.example;

            import io.kestrel.aot.annotations.Kestrel;

            @Kestrel
            public class PlainApp {}
            """);
    Compilation compilation =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(app);
    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("com.example.PlainApp_AotApplication")
        .contentsAsUtf8String()
        .doesNotContain("RateLimiter.exceptionMapper()");
    org.assertj.core.api.Assertions.assertThat(new RateLimitRouteGuardGenerator().order())
        .isEqualTo(-500);
    org.assertj.core.api.Assertions.assertThat(new RateLimitAotExtension().hasErrors()).isFalse();
  }
}
