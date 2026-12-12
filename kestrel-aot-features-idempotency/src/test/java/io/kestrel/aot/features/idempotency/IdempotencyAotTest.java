package io.kestrel.aot.features.idempotency;

import static com.google.testing.compile.CompilationSubject.assertThat;

import javax.tools.JavaFileObject;

import io.kestrel.aot.core.KestrelAotProcessor;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.Compiler;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

class IdempotencyAotTest {

  @Test
  void generatesDefaultInMemoryStoreAndRouteFilters() {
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
            "com.example.OrderRoutes",
            """
            package com.example;

            import io.kestrel.aot.annotations.Patch;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.PathParam;
            import io.kestrel.aot.annotations.Post;
            import io.kestrel.aot.annotations.Put;
            import io.kestrel.aot.annotations.Text;
            import io.kestrel.aot.idempotency.Idempotent;

            @Path("/orders")
            public final class OrderRoutes {

              @Post("/{id}/pay")
              @Text
              @Idempotent(ttl = "PT1H", required = true, header = "X-Idem-Key")
              public String pay(@PathParam("id") String id) {
                return "paid:" + id;
              }

              @Put("/{id}")
              @Text
              @Idempotent
              public String replace(@PathParam("id") String id) {
                return "replaced:" + id;
              }

              @Patch("/{id}")
              @Text
              @Idempotent(ttl = "PT5M")
              public String patch(@PathParam("id") String id) {
                return "patched:" + id;
              }
            }
            """);

    Compilation compilation =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(app, controller);
    assertThat(compilation).succeeded();

    var appSource =
        assertThat(compilation)
            .generatedSourceFile("com.example.App_AotApplication")
            .contentsAsUtf8String();
    appSource.contains("InMemoryIdempotencyStore.builder().build()");

    var providerSource =
        assertThat(compilation)
            .generatedSourceFile("com.example.OrderRoutes_RouteProvider")
            .contentsAsUtf8String();
    providerSource.contains(
        "this.kestrelIdempotencyFilter0 = IdempotencyFilter.builder(this.guardBean0)"
            + ".ttl(Duration.ofSeconds(3600L)).required(true).headerName(\"X-Idem-Key\").build();");
    providerSource.contains(
        "this.kestrelIdempotencyFilter1 = IdempotencyFilter.builder(this.guardBean0)"
            + ".ttl(Duration.ofSeconds(86400L)).required(false).headerName(\"Idempotency-Key\")"
            + ".build();");
    providerSource.contains(
        "this.kestrelIdempotencyFilter2 = IdempotencyFilter.builder(this.guardBean0)"
            + ".ttl(Duration.ofSeconds(300L)).required(false).headerName(\"Idempotency-Key\")"
            + ".build();");
    providerSource.contains("this.kestrelIdempotencyFilter0.execute(req, res,");
    providerSource.contains("this.kestrelIdempotencyFilter1.execute(req, res,");
    providerSource.contains("this.kestrelIdempotencyFilter2.execute(req, res,");
  }

  @Test
  void wiresCustomIdempotencyStoreBeanWhenProvided() {
    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.App",
            """
            package com.example;

            import io.kestrel.aot.annotations.Bean;
            import io.kestrel.aot.annotations.Factory;
            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.idempotency.IdempotencyStore;
            import io.kestrel.idempotency.InMemoryIdempotencyStore;

            @Kestrel
            @Factory
            public class App {
              @Bean
              public IdempotencyStore customStore() {
                return InMemoryIdempotencyStore.builder().maxEntries(500).build();
              }
            }
            """);

    JavaFileObject controller =
        JavaFileObjects.forSourceString(
            "com.example.PayRoutes",
            """
            package com.example;

            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Post;
            import io.kestrel.aot.annotations.Text;
            import io.kestrel.aot.idempotency.Idempotent;

            @Path("/pay")
            public final class PayRoutes {
              @Post("/")
              @Text
              @Idempotent
              public String pay() {
                return "ok";
              }
            }
            """);

    Compilation compilation =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(app, controller);
    assertThat(compilation).succeeded();

    var source =
        assertThat(compilation)
            .generatedSourceFile("com.example.App_AotApplication")
            .contentsAsUtf8String();
    source.doesNotContain("InMemoryIdempotencyStore");
    source.contains("new PayRoutes_RouteProvider(bean2, bean1)");

    var providerSource =
        assertThat(compilation)
            .generatedSourceFile("com.example.PayRoutes_RouteProvider")
            .contentsAsUtf8String();
    providerSource.contains("IdempotencyFilter.builder(this.guardBean0)");
  }

  @Test
  void skipsFilterWhenNoIdempotentRoutesExist() {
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
        .doesNotContain("IdempotencyFilter");
  }

  @Test
  void rejectsInvalidIdempotentTargetsAndAttributes() {
    JavaFileObject nonPath =
        JavaFileObjects.forSourceString(
            "com.example.PlainService",
            """
            package com.example;

            import io.kestrel.aot.annotations.Post;
            import io.kestrel.aot.idempotency.Idempotent;

            public class PlainService {
              @Post("/x")
              @Idempotent
              public String x() {
                return "x";
              }
            }
            """);
    assertThat(Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(nonPath))
        .failed();

    JavaFileObject badRoutes =
        JavaFileObjects.forSourceString(
            "com.example.BadRoutes",
            """
            package com.example;

            import io.kestrel.aot.annotations.Delete;
            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Post;
            import io.kestrel.aot.annotations.Text;
            import io.kestrel.aot.idempotency.Idempotent;

            @Path("/bad")
            public class BadRoutes {

              @Get("/g")
              @Text
              @Idempotent
              public String getRoute() {
                return "g";
              }

              @Delete("/d")
              @Text
              @Idempotent
              public String deleteRoute() {
                return "d";
              }

              @Idempotent
              public void nonRoute() {}

              @Post("/priv")
              @Text
              @Idempotent
              private String priv() {
                return "p";
              }

              @Post("/attrs")
              @Text
              @Idempotent(ttl = "PT0S", header = " ")
              public String badAttrs() {
                return "a";
              }

              @Post("/neg")
              @Text
              @Idempotent(ttl = "-PT1S")
              public String negTtl() {
                return "n";
              }

              @Post("/empty")
              @Text
              @Idempotent(ttl = " ")
              public String emptyTtl() {
                return "e";
              }

              @Post("/invalid")
              @Text
              @Idempotent(ttl = "not-a-duration")
              public String invalidTtl() {
                return "i";
              }

              @Post("/subms")
              @Text
              @Idempotent(ttl = "PT0.0001S")
              public String subMsTtl() {
                return "s";
              }

              @Post("/stat")
              @Text
              @Idempotent
              public static String stat() {
                return "st";
              }
            }
            """);

    Compilation bad = Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(badRoutes);
    assertThat(bad).failed();
    assertThat(bad).hadErrorContaining("not allowed on @Get or @Delete");
    assertThat(bad).hadErrorContaining("requires @Post, @Put, or @Patch");
    assertThat(bad).hadErrorContaining("must not be private or static");
    assertThat(bad).hadErrorContaining("positive ISO-8601 duration");
    assertThat(bad).hadErrorContaining("header must not be blank");

    JavaFileObject multipartRoute =
        JavaFileObjects.forSourceString(
            "com.example.MultipartRoutes",
            """
            package com.example;

            import io.kestrel.aot.annotations.Multipart;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Post;
            import io.kestrel.aot.annotations.Text;
            import io.kestrel.aot.idempotency.Idempotent;

            @Path("/upload")
            public class MultipartRoutes {
              @Post("/")
              @Multipart
              @Text
              @Idempotent
              public String upload() {
                return "ok";
              }

              @Post("/part")
              @Text
              @Idempotent
              public String partUpload(@io.kestrel.aot.annotations.Part("file") byte[] file) {
                return "ok";
              }
            }
            """);
    Compilation multipartBad =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(multipartRoute);
    assertThat(multipartBad).failed();
    assertThat(multipartBad)
        .hadErrorContaining("@Idempotent is not supported on @Multipart routes");
  }

  @Test
  void coversPathNormalizationAndNoOpContribution() {
    JavaFileObject appOnly =
        JavaFileObjects.forSourceString(
            "com.example.AppOnly",
            """
            package com.example;

            import io.kestrel.aot.annotations.Kestrel;

            @Kestrel
            public class AppOnly {}
            """);
    assertThat(Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(appOnly))
        .succeeded();

    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.App",
            """
            package com.example;

            import io.kestrel.aot.annotations.Kestrel;

            @Kestrel
            public class App {}
            """);

    JavaFileObject rootRoute =
        JavaFileObjects.forSourceString(
            "com.example.RootRoutes",
            """
            package com.example;

            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Post;
            import io.kestrel.aot.annotations.Text;
            import io.kestrel.aot.idempotency.Idempotent;

            @Path("items/")
            public final class RootRoutes {

              @Post("")
              @Text
              @Idempotent
              public String root() {
                return "root";
              }

              @Post("create")
              @Text
              @Idempotent
              public String create() {
                return "create";
              }
            }
            """);

    Compilation compilation =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(app, rootRoute);
    assertThat(compilation).succeeded();
    var providerSource =
        assertThat(compilation)
            .generatedSourceFile("com.example.RootRoutes_RouteProvider")
            .contentsAsUtf8String();
    providerSource.contains("router.post(\"/items\"");
    providerSource.contains("router.post(\"/items/create\"");
    providerSource.contains("IdempotencyFilter.builder(this.guardBean0)");
  }

  @Test
  @SuppressWarnings("NullAway")
  void scopesIdempotencyKeyByPrincipalSubjectWhenSecurityContextIsPresent() {
    JavaFileObject principal =
        JavaFileObjects.forSourceString(
            "io.kestrel.security.Principal",
            """
            package io.kestrel.security;
            public interface Principal {
              String subject();
            }
            """);
    JavaFileObject securityContext =
        JavaFileObjects.forSourceString(
            "io.kestrel.security.SecurityContext",
            """
            package io.kestrel.security;
            import java.util.Optional;
            public final class SecurityContext {
              public static Optional<Principal> current() {
                return Optional.empty();
              }
            }
            """);
    JavaFileObject controller =
        JavaFileObjects.forSourceString(
            "com.example.SecuredOrderRoutes",
            """
            package com.example;

            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Post;
            import io.kestrel.aot.annotations.Text;
            import io.kestrel.aot.idempotency.Idempotent;

            @Path("/secured-orders")
            public final class SecuredOrderRoutes {
              @Post("/")
              @Text
              @Idempotent
              public String create() {
                return "ok";
              }
            }
            """);

    Compilation compilation =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(principal, securityContext, controller);
    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("com.example.SecuredOrderRoutes_RouteProvider")
        .contentsAsUtf8String()
        .contains("SecurityContext.current().map(Principal::subject).orElse(null)");

    // Exercise RouteGuardGenerator defensive branches directly
    var guard = new IdempotencyRouteGuardGenerator();
    org.assertj.core.api.Assertions.assertThat(guard.order()).isZero();
    org.assertj.core.api.Assertions.assertThat(
            guard.optionalBeanFallbacks(null, java.util.List.of()))
        .isEmpty();
    var mockMethod =
        (javax.lang.model.element.ExecutableElement)
            java.lang.reflect.Proxy.newProxyInstance(
                javax.lang.model.element.ExecutableElement.class.getClassLoader(),
                new Class<?>[] {javax.lang.model.element.ExecutableElement.class},
                (p, m, a) -> null);
    org.assertj.core.api.Assertions.assertThat(
            guard.generateRouteWrapper(
                null,
                mockMethod,
                new io.kestrel.aot.api.RouteWrapperContext(
                    com.palantir.javapoet.TypeSpec.classBuilder("Dummy"),
                    com.palantir.javapoet.MethodSpec.constructorBuilder(),
                    java.util.Map.of(),
                    "req",
                    "res",
                    "req",
                    "res")))
        .isEmpty();
  }
}
