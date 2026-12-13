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

  @Test
  void rejectsInvalidHttpCachingTargetsAndSsePrefixConflict() {
    JavaFileObject badTargets =
        JavaFileObjects.forSourceString(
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
    assertThat(compile(badTargets)).failed();

    JavaFileObject badMethods =
        JavaFileObjects.forSourceString(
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
    assertThat(compile(badMethods)).failed();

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
  void rejectsInvalidHttpPrimitivesAndAbstractApp() {
    JavaFileObject badPagination =
        JavaFileObjects.forSourceString(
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
    assertThat(compile(badPagination)).failed();

    JavaFileObject badSse =
        JavaFileObjects.forSourceString(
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
    assertThat(compile(badSse)).failed();
  }

  @Test
  void rejectsInvalidSseMultipartAndPaginationBounds() {
    String h = "package com.example; import io.kestrel.aot.annotations.*; ";
    String[] invalidPrimitiveSources = {
      h
          + "@Path(\"/p1\") public final class B1 { @Get @Sse @Multipart public void s(io.kestrel.http.SseEmitter e) {} }",
      h
          + "@Path(\"/p2\") public final class B2 { @Post @Multipart(maxBytes = 0) public void m(io.kestrel.http.MultipartForm f) {} }",
      h
          + "@Path(\"/p3\") public final class B3 { @Post @Multipart(maxParts = 0) public void m(io.kestrel.http.MultipartForm f) {} }",
      h
          + "@Path(\"/p4\") public final class B4 { @Post @Multipart public void m(@Body String b) {} }",
      h
          + "@Path(\"/p5\") public final class B5 { @Post public void m(@Part(\"f\") io.kestrel.http.MultipartPart p) {} }",
      h
          + "@Path(\"/p6\") public final class B6 { @Get public String p(@Pagination(defaultLimit = 0) io.kestrel.PageRequest r) { return \"x\"; } }",
      h
          + "@Path(\"/p7\") public final class B7 { @Get public String p(@Pagination(defaultLimit = 10, maxLimit = 5) io.kestrel.PageRequest r) { return \"x\"; } }",
      h
          + "@Path(\"/p8\") public final class B8 { @Get public String p(@Pagination String r) { return \"x\"; } }",
      h
          + "@Path(\"/p9\") public final class B9 { @Get public String p(io.kestrel.http.SseEmitter e) { return \"x\"; } }",
      h
          + "@Path(\"/p10\") public final class B10 { @Post public void p(io.kestrel.http.MultipartForm f) {} }"
    };
    for (int i = 0; i < invalidPrimitiveSources.length; i++) {
      assertThat(
              compile(
                  JavaFileObjects.forSourceString(
                      "com.example.B" + (i + 1), invalidPrimitiveSources[i])))
          .failed();
    }
  }

  @Test
  void honorsVerboseFlagAndCompressOverrides() {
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
  void rejectsInvalidCompressCacheControlPartAndSupportsMethodCompressOverride() throws Exception {
    String h = "package com.example;\nimport io.kestrel.aot.annotations.*;\n";
    String[] bad = {
      h
          + "@Path(\"/p11\") public final class C1 { @Post @Multipart public void m(@Part(\"\") String s) {} }",
      h + "@Compress public final class C2 {}",
      h + "@Path(\"/p13\") public final class C3 { @Compress public String m() { return \"x\"; } }",
      h
          + "@Path(\"/p14\") public final class C4 { @Get @Compress(minBytes = -1) public String m() { return \"x\"; } }",
      h + "@CacheControl(maxAgeSeconds = 10) public final class C5 {}",
      h
          + "@Path(\"/p15\") public final class C6 { @Get @Compress private String m() { return \"x\"; } }",
      h
          + "@Path(\"/p16\") public final class C7 { @Get @Sse @Compress public void m(io.kestrel.http.SseEmitter e) {} }"
    };
    for (int i = 0; i < bad.length; i++) {
      assertThat(compile(JavaFileObjects.forSourceString("com.example.C" + (i + 1), bad[i])))
          .failed();
    }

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
}
