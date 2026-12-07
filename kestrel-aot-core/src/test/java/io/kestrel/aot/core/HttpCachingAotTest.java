package io.kestrel.aot.core;

import static com.google.testing.compile.CompilationSubject.assertThat;

import javax.tools.JavaFileObject;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.Compiler;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

class HttpCachingAotTest {

  @Test
  void generatesCompressionAndConditionalGetFiltersAndDirectHeaders() {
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
            "com.example.CatalogRoutes",
            """
            package com.example;

            import io.kestrel.aot.annotations.CacheControl;
            import io.kestrel.aot.annotations.Compress;
            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.PathParam;
            import io.kestrel.aot.annotations.Text;

            @Path("/catalog")
            @Compress(minBytes = 256)
            public final class CatalogRoutes {

              @Get("/items/{id}")
              @Text
              @CacheControl(isPublic = true, maxAge = "PT5M", mustRevalidate = true, etag = true)
              public String getItem(@PathParam("id") String id) {
                return "item:" + id;
              }

              @Get("/secret")
              @Text
              @CacheControl(noStore = true)
              @Compress(minBytes = 128)
              public String secret() {
                return "secret";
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
    appSource.contains(
        "CompressionFilter.builder().forRoute(\"GET\", \"/catalog/items/{id}\")"
            + ".minResponseBytes(256).build()");
    appSource.contains(
        "CompressionFilter.builder().forRoute(\"GET\", \"/catalog/secret\")"
            + ".minResponseBytes(128).build()");
    appSource.doesNotContain("CompressionFilter.builder().minResponseBytes(512)");
    appSource.doesNotContain("CompressionFilter.builder().forPathPrefix(\"/catalog\")");
    appSource.contains(
        "ConditionalGetFilter.builder().etag(true).forRoute(\"GET\", \"/catalog/items/{id}\")"
            + ".cacheControl(CacheControl.builder().isPublic().maxAge(Duration.ofSeconds(300L))"
            + ".mustRevalidate().build()).build()");

    var providerSource =
        assertThat(compilation)
            .generatedSourceFile("com.example.CatalogRoutes_RouteProvider")
            .contentsAsUtf8String();
    providerSource.contains("res.header(HttpHeaderNames.CACHE_CONTROL, \"no-store\")");
  }

  @Test
  void rejectsInvalidCompressAndCacheControlDeclarations() {
    JavaFileObject badClass =
        JavaFileObjects.forSourceString(
            "com.example.BadClass",
            """
            package com.example;

            import io.kestrel.aot.annotations.CacheControl;
            import io.kestrel.aot.annotations.Compress;

            @Compress(minBytes = -1)
            @CacheControl(noStore = true, isPublic = true)
            public class BadClass {}
            """);
    Compilation badClassComp =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(badClass);
    assertThat(badClassComp).failed();
    assertThat(badClassComp).hadErrorContaining("@Compress minBytes must be >= 0");
    assertThat(badClassComp).hadErrorContaining("@CacheControl on a class requires @Path");

    JavaFileObject badRoutes =
        JavaFileObjects.forSourceString(
            "com.example.BadRoutes",
            """
            package com.example;

            import io.kestrel.aot.annotations.CacheControl;
            import io.kestrel.aot.annotations.Compress;
            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Sse;
            import io.kestrel.aot.annotations.Text;
            import io.kestrel.http.SseEmitter;

            @Path("/bad")
            @CacheControl
            public class BadRoutes {

              @Get("/sse")
              @Sse
              @Compress
              @CacheControl(etag = true)
              public void events(SseEmitter emitter) {}

              @Get("/neg")
              @Text
              @CacheControl(maxAge = "-PT1S")
              public String neg() {
                return "n";
              }

              @Get("/bad-dur")
              @Text
              @CacheControl(maxAge = "invalid")
              public String badDur() {
                return "b";
              }

              @Get("/combo")
              @Text
              @CacheControl(noStore = true, maxAge = "PT1M")
              public String combo() {
                return "c";
              }

              @Get("/priv")
              @Text
              @Compress
              private String priv() {
                return "p";
              }
            }
            """);
    Compilation badRoutesComp =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(badRoutes);
    assertThat(badRoutesComp).failed();
    assertThat(badRoutesComp).hadErrorContaining("must specify at least one directive");
    assertThat(badRoutesComp).hadErrorContaining("not supported on @Sse");
    assertThat(badRoutesComp).hadErrorContaining("maxAge must not be negative");
    assertThat(badRoutesComp).hadErrorContaining("valid ISO-8601 duration");
    assertThat(badRoutesComp).hadErrorContaining("cannot be combined with isPublic or maxAge");
    assertThat(badRoutesComp).hadErrorContaining("must not be private or static");
  }

  @Test
  void emitsCacheControlOnlyWhenOptionalPresentAndBeforeResponseSend() {
    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.CachingApp",
            """
            package com.example;

            import io.kestrel.aot.annotations.Compress;
            import io.kestrel.aot.annotations.Kestrel;

            @Kestrel
            @Compress(minBytes = 512)
            public class CachingApp {}
            """);

    JavaFileObject controller =
        JavaFileObjects.forSourceString(
            "com.example.CachingRoutes",
            """
            package com.example;

            import io.kestrel.Response;
            import io.kestrel.aot.annotations.CacheControl;
            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Text;
            import java.util.Optional;

            @Path("/cache")
            @CacheControl(noStore = true)
            public class CachingRoutes {

              @Get("/opt")
              @Text
              public Optional<String> opt() {
                return Optional.empty();
              }

              @Get("/resp")
              @Text
              public Response<String> resp() {
                return Response.ok("hi");
              }

              @Get("/void")
              public void empty() {}

              @Get("/nocache")
              @Text
              @CacheControl(noCache = true, mustRevalidate = true, etag = true)
              public String noCache() {
                return "fresh";
              }
            }
            """);

    Compilation compilation =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(app, controller);
    assertThat(compilation).succeeded();

    assertThat(compilation)
        .generatedSourceFile("com.example.CachingApp_AotApplication")
        .contentsAsUtf8String()
        .contains("CompressionFilter.builder().minResponseBytes(512).build()");

    var provider =
        assertThat(compilation)
            .generatedSourceFile("com.example.CachingRoutes_RouteProvider")
            .contentsAsUtf8String();
    provider.contains("if (kestrelResultOpt.isPresent())");
    provider.contains(
        "if (kestrelResponse.status() >= 200 && kestrelResponse.status() < 300"
            + " && !kestrelResponse.hasHeader(HttpHeaderNames.CACHE_CONTROL))");
    provider.contains("res.notFound()");
    provider.contains("res.noContent()");
  }

  @Test
  void rejectsRawOptionalParameterAndReturn() {
    JavaFileObject bad =
        JavaFileObjects.forSourceString(
            "com.example.RawOptRoutes",
            """
            package com.example;

            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.HeaderParam;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Text;
            import java.util.Optional;

            @Path("/raw")
            public class RawOptRoutes {

              @Get("/param")
              @Text
              public String withRawParam(@HeaderParam("X-Foo") Optional raw) {
                return "ok";
              }
            }
            """);

    Compilation compilation =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(bad);
    assertThat(compilation).failed();
    assertThat(compilation).hadErrorContaining("Raw Optional parameter is not supported");
  }

  @Test
  void emitsControllerLevelCompressPrefixAndConditionalGet() {
    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.PrefixApp",
            """
            package com.example;

            import io.kestrel.aot.annotations.Kestrel;

            @Kestrel
            public class PrefixApp {}
            """);

    JavaFileObject controller =
        JavaFileObjects.forSourceString(
            "com.example.PrefixRoutes",
            """
            package com.example;

            import io.kestrel.aot.annotations.CacheControl;
            import io.kestrel.aot.annotations.Compress;
            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Text;

            @Path("/prefix")
            @Compress(minBytes = 128)
            @CacheControl(etag = true, maxAge = "PT10S")
            public class PrefixRoutes {

              @Get("/hello")
              @Text
              public String hello() {
                return "hello";
              }
            }
            """);

    Compilation compilation =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(app, controller);
    assertThat(compilation).succeeded();

    var appSrc =
        assertThat(compilation)
            .generatedSourceFile("com.example.PrefixApp_AotApplication")
            .contentsAsUtf8String();
    appSrc.contains("CompressionFilter.builder().forPathPrefix(\"/prefix\").minResponseBytes(128)");
    appSrc.contains("ConditionalGetFilter.builder().etag(true).forPathPrefix(\"/prefix\")");
  }
}
