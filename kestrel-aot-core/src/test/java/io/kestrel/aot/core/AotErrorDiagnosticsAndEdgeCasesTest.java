package io.kestrel.aot.core;

import static com.google.testing.compile.CompilationSubject.assertThat;

import javax.tools.JavaFileObject;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.Compiler;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

public class AotErrorDiagnosticsAndEdgeCasesTest {

  private static Compilation compile(JavaFileObject... files) {
    return Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(files);
  }

  private static void assertFails(String className, String source) {
    assertThat(compile(JavaFileObjects.forSourceString(className, source))).failed();
  }

  @Test
  void rejectsCacheControlAndCompressWithoutPath() {
    assertFails(
        "com.example.BadCacheTargets",
        """
        package com.example;

        import io.kestrel.aot.annotations.CacheControl;
        import io.kestrel.aot.annotations.Compress;

        public final class BadCacheTargets {
          @CacheControl(isPublic = true)
          public String noPath() {
            return "x";
          }

          @Compress
          public String noPathCompress() {
            return "x";
          }
        }
        """);
  }

  @Test
  void rejectsInvalidHttpCachingMethodTargets() {
    assertFails(
        "com.example.BadCacheMethods",
        """
        package com.example;

        import io.kestrel.aot.annotations.CacheControl;
        import io.kestrel.aot.annotations.Compress;
        import io.kestrel.aot.annotations.Get;
        import io.kestrel.aot.annotations.Path;

        @Path("/bad")
        public final class BadCacheMethods {
          @Get("/priv")
          @CacheControl(isPublic = true)
          private String priv() {
            return "x";
          }

          @CacheControl(isPublic = true)
          public String noVerb() {
            return "x";
          }

          @Get("/priv-c")
          @Compress
          private String privC() {
            return "x";
          }
        }
        """);
  }

  @Test
  void avoidsPrefixFilterWhenControllerContainsSseRoute() {
    JavaFileObject sseController =
        JavaFileObjects.forSourceString(
            "com.example.SseCacheApp",
            """
            package com.example;

            import io.kestrel.aot.annotations.CacheControl;
            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Sse;
            import io.kestrel.aot.annotations.Text;
            import io.kestrel.http.SseEmitter;

            @Kestrel
            @Path("/sse-cache")
            @CacheControl(etag = true)
            public final class SseCacheApp {
              @Get("/events")
              @Sse
              public void events(SseEmitter emitter) {}

              @Get("/data")
              @Text
              public String data() {
                return "ok";
              }
            }
            """);
    Compilation sseComp = compile(sseController);
    assertThat(sseComp).succeeded();
    assertThat(sseComp)
        .generatedSourceFile("com.example.SseCacheApp_AotApplication")
        .contentsAsUtf8String()
        .contains(".forRoute(\"GET\", \"/sse-cache/data\")");
  }

  @Test
  void rejectsPaginationOnMethodAndSseWithNonVoidReturn() {
    assertFails(
        "com.example.BadPaginationRoutes",
        """
        package com.example;

        import io.kestrel.aot.annotations.Get;
        import io.kestrel.aot.annotations.Pagination;
        import io.kestrel.aot.annotations.Path;

        @Path("/badpage")
        public final class BadPaginationRoutes {
          @Get
          @Pagination
          public String bad() {
            return "x";
          }
        }
        """);
    assertFails(
        "com.example.BadSseRoutes",
        """
        package com.example;

        import io.kestrel.aot.annotations.Get;
        import io.kestrel.aot.annotations.Path;
        import io.kestrel.aot.annotations.Sse;

        @Path("/badsse")
        public final class BadSseRoutes {
          @Get
          @Sse
          public String bad() {
            return "x";
          }
        }
        """);
  }

  @Test
  void rejectsInvalidMultipartBoundsAndPartMismatch() {
    String h = "package com.example; import io.kestrel.aot.annotations.*; ";
    assertFails(
        "com.example.B1",
        h
            + "@Path(\"/p1\") public final class B1 { @Get @Sse @Multipart public void s(io.kestrel.http.SseEmitter e) {} }");
    assertFails(
        "com.example.B2",
        h
            + "@Path(\"/p2\") public final class B2 { @Post @Multipart(maxBytes = 0) public void m(io.kestrel.http.MultipartForm f) {} }");
    assertFails(
        "com.example.B3",
        h
            + "@Path(\"/p3\") public final class B3 { @Post @Multipart(maxParts = 0) public void m(io.kestrel.http.MultipartForm f) {} }");
    assertFails(
        "com.example.B4",
        h
            + "@Path(\"/p4\") public final class B4 { @Post @Multipart public void m(@Body String b) {} }");
    assertFails(
        "com.example.B5",
        h
            + "@Path(\"/p5\") public final class B5 { @Post public void m(@Part(\"f\") io.kestrel.http.MultipartPart p) {} }");
  }

  @Test
  void rejectsInvalidPaginationAndMissingHttpPrimitiveAnnotations() {
    String h = "package com.example; import io.kestrel.aot.annotations.*; ";
    assertFails(
        "com.example.B6",
        h
            + "@Path(\"/p6\") public final class B6 { @Get public String p(@Pagination(defaultLimit = 0) io.kestrel.PageRequest r) { return \"x\"; } }");
    assertFails(
        "com.example.B7",
        h
            + "@Path(\"/p7\") public final class B7 { @Get public String p(@Pagination(defaultLimit = 10, maxLimit = 5) io.kestrel.PageRequest r) { return \"x\"; } }");
    assertFails(
        "com.example.B8",
        h
            + "@Path(\"/p8\") public final class B8 { @Get public String p(@Pagination String r) { return \"x\"; } }");
    assertFails(
        "com.example.B9",
        h
            + "@Path(\"/p9\") public final class B9 { @Get public String p(io.kestrel.http.SseEmitter e) { return \"x\"; } }");
    assertFails(
        "com.example.B10",
        h
            + "@Path(\"/p10\") public final class B10 { @Post public void p(io.kestrel.http.MultipartForm f) {} }");
  }

  @Test
  void honorsVerboseFlagAndSseCompressOverrides() {
    JavaFileObject verboseApp =
        JavaFileObjects.forSourceString(
            "com.example.VerboseCompressController",
            """
            package com.example;
            import io.kestrel.aot.annotations.*;
            import io.kestrel.http.SseEmitter;
            @Kestrel
            @Path("/vc")
            @Compress
            public final class VerboseCompressController {
              @Get("/stream")
              @Sse
              public void stream(SseEmitter e) {}

              @Get("/raw")
              @Compress(minBytes = 64)
              @Text
              public String raw() { return "ok"; }
            }
            """);
    var proc = new KestrelAotProcessor();
    Compilation comp =
        com.google.testing.compile.Compiler.javac()
            .withProcessors(proc)
            .withOptions("-Akestrel.aot.verbose=true")
            .compile(verboseApp);
    assertThat(comp).succeeded();
    assertThat(comp).hadNoteContaining("Loaded extension");
    org.assertj.core.api.Assertions.assertThat(proc.getSupportedOptions())
        .contains("kestrel.aot.verbose", "kestrel.guardrails");
  }

  @Test
  void rejectsInvalidPartValueAndClassCacheControlOrCompress() {
    String h = "package com.example;\nimport io.kestrel.aot.annotations.*;\n";
    assertFails(
        "com.example.C1",
        h
            + "@Path(\"/p11\") public final class C1 { @Post @Multipart public void m(@Part(\"\") String s) {} }");
    assertFails("com.example.C2", h + "@Compress public final class C2 {}");
    assertFails("com.example.C5", h + "@CacheControl(maxAgeSeconds = 10) public final class C5 {}");
  }

  @Test
  void rejectsInvalidMethodCompressDeclarations() {
    String h = "package com.example;\nimport io.kestrel.aot.annotations.*;\n";
    assertFails(
        "com.example.C3",
        h
            + "@Path(\"/p13\") public final class C3 { @Compress public String m() { return \"x\"; } }");
    assertFails(
        "com.example.C4",
        h
            + "@Path(\"/p14\") public final class C4 { @Get @Compress(minBytes = -1) public String m() { return \"x\"; } }");
    assertFails(
        "com.example.C6",
        h
            + "@Path(\"/p15\") public final class C6 { @Get @Compress private String m() { return \"x\"; } }");
    assertFails(
        "com.example.C7",
        h
            + "@Path(\"/p16\") public final class C7 { @Get @Sse @Compress public void m(io.kestrel.http.SseEmitter e) {} }");
  }

  @Test
  void emitsRouteLevelFilterWhenMethodCompressOverridesController() {
    JavaFileObject overrideCtrl =
        JavaFileObjects.forSourceString(
            "com.example.CompressOverrideCtrl",
            """
            package com.example;
            import io.kestrel.aot.annotations.*;
            @Kestrel
            @Path("/ov")
            @Compress
            public final class CompressOverrideCtrl {
              @Get("/a") @Text public String a() { return "a"; }
              @Get("/b") @Compress(minBytes = 128) @Text public String b() { return "b"; }
            }
            """);
    Compilation overrideComp = compile(overrideCtrl);
    assertThat(overrideComp).succeeded();
    assertThat(overrideComp)
        .generatedSourceFile("com.example.CompressOverrideCtrl_AotApplication")
        .contentsAsUtf8String()
        .doesNotContain("forPathPrefix");
  }

  @Test
  void emitsSseAndPaginationCodegenHelpers() {
    var sseBlock = com.palantir.javapoet.CodeBlock.builder();
    HttpPrimitivesCodegen.emitSseCall(sseBlock, com.palantir.javapoet.CodeBlock.of("run()"));
    org.assertj.core.api.Assertions.assertThat(sseBlock.build().toString())
        .contains("res.sse(kestrelSse ->")
        .contains("run();");

    var pagBlock = com.palantir.javapoet.CodeBlock.builder();
    var pagAnn =
        (io.kestrel.aot.annotations.Pagination)
            java.lang.reflect.Proxy.newProxyInstance(
                io.kestrel.aot.annotations.Pagination.class.getClassLoader(),
                new Class<?>[] {io.kestrel.aot.annotations.Pagination.class},
                (p, m, a) ->
                    switch (m.getName()) {
                      case "defaultLimit" -> 10;
                      case "maxLimit" -> 50;
                      default -> io.kestrel.aot.annotations.Pagination.class;
                    });
    HttpPrimitivesCodegen.emitPaginationBinding(pagBlock, pagAnn, "pageReq");
    org.assertj.core.api.Assertions.assertThat(pagBlock.build().toString())
        .contains("PageRequest.fromQuery(req, 10, 50)");
  }

  @Test
  void skipsFinalBeanWiringWhenPriorRoundRaisedError() {
    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.ErrApp",
            """
            package com.example;

            import io.kestrel.aot.annotations.Kestrel;

            @Kestrel
            public class ErrApp {}
            """);
    JavaFileObject brokenDep =
        JavaFileObjects.forSourceString(
            "com.example.UnwiredDep",
            """
            package com.example;

            public class UnwiredDep {}
            """);
    JavaFileObject brokenRoutes =
        JavaFileObjects.forSourceString(
            "com.example.BrokenRoutes",
            """
            package com.example;

            import io.kestrel.aot.annotations.Body;
            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Path;

            @Path("/broken")
            public class BrokenRoutes {
              public BrokenRoutes(UnwiredDep dep) {}

              @Get
              public String ok(@Body String invalidGetBody) {
                return "ok";
              }
            }
            """);

    Compilation comp = compile(app, brokenDep, brokenRoutes);
    assertThat(comp).failed();
    org.assertj.core.api.Assertions.assertThat(comp.errors())
        .noneMatch(diag -> diag.getMessage(null).contains("Unsupported constructor parameter"));
  }
}
