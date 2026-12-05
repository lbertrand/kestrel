package io.kestrel.aot.features.idempotency;

import static com.google.testing.compile.CompilationSubject.assertThat;

import javax.tools.JavaFileObject;

import io.kestrel.aot.KestrelAotProcessor;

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

    var source =
        assertThat(compilation)
            .generatedSourceFile("com.example.App_AotApplication")
            .contentsAsUtf8String();
    source.contains("var kestrelIdempotencyStore = InMemoryIdempotencyStore.builder().build();");
    source.contains(
        "IdempotencyFilter.builder(kestrelIdempotencyStore).forRoute(\"POST\", \"/orders/{id}/pay\")");
    source.contains(
        "IdempotencyFilter.builder(kestrelIdempotencyStore).forRoute(\"PUT\", \"/orders/{id}\")");
    source.contains(
        "IdempotencyFilter.builder(kestrelIdempotencyStore).forRoute(\"PATCH\", \"/orders/{id}\")");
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
    source.doesNotContain("var kestrelIdempotencyStore =");
    source.contains("IdempotencyFilter.builder(bean1).forRoute(\"POST\", \"/pay\")");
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
    var source =
        assertThat(compilation)
            .generatedSourceFile("com.example.App_AotApplication")
            .contentsAsUtf8String();
    source.contains("forRoute(\"POST\", \"/items\")");
    source.contains("forRoute(\"POST\", \"/items/create\")");
  }
}
