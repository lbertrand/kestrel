package io.kestrel.aot.core;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import javax.tools.JavaFileObject;
import javax.tools.StandardLocation;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

class HttpPrimitivesAotTest {

  @Test
  void generatesPaginationSseAndMultipartRoutes() throws IOException {
    JavaFileObject controller =
        JavaFileObjects.forSourceString(
            "com.example.FeedRoutes",
            """
            package com.example;

            import java.util.List;
            import java.util.Optional;

            import io.kestrel.PageRequest;
            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Multipart;
            import io.kestrel.aot.annotations.Pagination;
            import io.kestrel.aot.annotations.Part;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Post;
            import io.kestrel.aot.annotations.Sse;
            import io.kestrel.http.MultipartForm;
            import io.kestrel.http.MultipartPart;
            import io.kestrel.http.SseEmitter;
            import io.kestrel.http.SseEvent;

            @Path("/feed")
            public class FeedRoutes {

              @Get("/items")
              public String items(@Pagination(defaultLimit = 10, maxLimit = 50) PageRequest page) {
                return page.offset() + ":" + page.limit();
              }

              @Get("/stream")
              @Sse
              public void stream(SseEmitter sse) {
                sse.send(SseEvent.data("hi"));
              }

              @Post("/upload")
              @Multipart(maxBytes = 2048, maxParts = 8)
              public String upload(
                  @Part("file") MultipartPart file,
                  @Part("thumb") Optional<MultipartPart> thumb,
                  @Part("tags") List<MultipartPart> tags,
                  @Part("title") String title,
                  @Part("desc") Optional<String> desc,
                  MultipartForm form) {
                return title + ":" + file.size() + ":" + form.parts().size();
              }
            }
            """);

    Compilation compilation = javac().withProcessors(new KestrelAotProcessor()).compile(controller);
    assertThat(compilation).succeeded();

    JavaFileObject provider =
        compilation
            .generatedFile(
                StandardLocation.SOURCE_OUTPUT, "com.example", "FeedRoutes_RouteProvider.java")
            .orElseThrow();
    String src = provider.getCharContent(false).toString();
    assertThat(src).contains("PageRequest.fromQuery(req, 10, 50)");
    assertThat(src).contains("res.sse(kestrelSse ->");
    assertThat(src).contains("controller.stream(kestrelSse);");
    assertThat(src).contains("try (var kestrelMultipart = req.multipart(2048L, 8))");
    assertThat(src).contains("kestrelMultipart.part(\"file\")");
    assertThat(src).contains("kestrelMultipart.part(\"thumb\")");
    assertThat(src).contains("kestrelMultipart.parts(\"tags\")");
    assertThat(src).contains("kestrelMultipart.field(\"title\")");
    assertThat(src).contains("kestrelMultipart.field(\"desc\")");
  }

  @Test
  void rejectsInvalidPaginationSseAndMultipartDeclarations() {
    assertError(
        """
        package com.example;
        import io.kestrel.aot.annotations.*;
        @Path("/bad")
        public class Bad {
          @Get("/p")
          public String p(@Pagination String wrongType) { return wrongType; }
        }
        """,
        "@Pagination parameter must have type io.kestrel.PageRequest");

    assertError(
        """
        package com.example;
        import io.kestrel.PageRequest;
        import io.kestrel.aot.annotations.*;
        @Path("/bad")
        public class Bad {
          @Get("/p")
          public String p(@Pagination(defaultLimit = 50, maxLimit = 10) PageRequest p) { return "x"; }
        }
        """,
        "@Pagination defaultLimit (50) must be <= maxLimit (10)");

    assertError(
        """
        package com.example;
        import io.kestrel.aot.annotations.*;
        import io.kestrel.http.SseEmitter;
        @Path("/bad")
        public class Bad {
          @Post("/s")
          @Sse
          public void s(SseEmitter sse) {}
        }
        """,
        "@Sse is only supported on @Get route methods");

    assertError(
        """
        package com.example;
        import io.kestrel.aot.annotations.*;
        import io.kestrel.http.SseEmitter;
        @Path("/bad")
        public class Bad {
          @Get("/s")
          @Sse
          public String s(SseEmitter sse) { return "x"; }
        }
        """,
        "must return void");

    assertError(
        """
        package com.example;
        import io.kestrel.aot.annotations.*;
        @Path("/bad")
        public class Bad {
          @Get("/s")
          @Sse
          public void s() {}
        }
        """,
        "must declare exactly one SseEmitter parameter");

    assertError(
        """
        package com.example;
        import io.kestrel.aot.annotations.*;
        import io.kestrel.http.SseEmitter;
        @Path("/bad")
        public class Bad {
          @Get("/s")
          public void s(SseEmitter sse) {}
        }
        """,
        "SseEmitter parameter requires @Sse");

    assertError(
        """
        package com.example;
        import io.kestrel.aot.annotations.*;
        @Path("/bad")
        public class Bad {
          @Get("/m")
          @Multipart
          public String m() { return "x"; }
        }
        """,
        "@Multipart is not supported on @Get route methods");

    assertError(
        """
        package com.example;
        import io.kestrel.aot.annotations.*;
        import io.kestrel.http.MultipartPart;
        @Path("/bad")
        public class Bad {
          @Post("/m")
          public String m(@Part("f") MultipartPart f) { return "x"; }
        }
        """,
        "@Part parameter requires @Multipart");

    assertError(
        """
        package com.example;
        import io.kestrel.aot.annotations.*;
        @Path("/bad")
        public class Bad {
          @Post("/m")
          @Multipart
          public String m(@Part("n") int badType) { return "x"; }
        }
        """,
        "@Part parameter type must be");
  }

  private static void assertError(String source, String expectedMessage) {
    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(JavaFileObjects.forSourceString("com.example.Bad", source));
    assertThat(compilation).failed();
    assertThat(compilation).hadErrorContaining(expectedMessage);
  }
}
