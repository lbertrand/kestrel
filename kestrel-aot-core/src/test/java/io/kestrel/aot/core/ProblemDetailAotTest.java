package io.kestrel.aot.core;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;

import java.io.File;
import java.util.Arrays;
import java.util.stream.Collectors;
import javax.tools.JavaFileObject;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

class ProblemDetailAotTest {

  private Iterable<File> getTestClasspath() {
    return Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
        .map(File::new)
        .collect(Collectors.toList());
  }

  @Test
  void shouldGenerateDirectProblemDetailCallsInRoutesAndExceptionHandlers() {
    JavaFileObject globalHandlers =
        JavaFileObjects.forSourceLines(
            "com.example.ProblemHandlers",
            "package com.example;",
            "import io.kestrel.ProblemDetail;",
            "import io.kestrel.aot.annotations.ExceptionHandler;",
            "import io.kestrel.exception.EntityNotFoundException;",
            "public class ProblemHandlers {",
            "  @ExceptionHandler",
            "  public ProblemDetail onNotFound(EntityNotFoundException ex) {",
            "    return ProblemDetail.notFound(ex.getMessage());",
            "  }",
            "}");

    JavaFileObject controller =
        JavaFileObjects.forSourceLines(
            "com.example.ProblemController",
            "package com.example;",
            "import io.kestrel.ProblemDetail;",
            "import io.kestrel.Response;",
            "import io.kestrel.aot.annotations.Body;",
            "import io.kestrel.aot.annotations.ExceptionHandler;",
            "import io.kestrel.aot.annotations.Get;",
            "import io.kestrel.aot.annotations.Path;",
            "import io.kestrel.aot.annotations.Post;",
            "@Path(\"/problems\")",
            "public class ProblemController {",
            "  @Get(\"/direct\")",
            "  public ProblemDetail direct() { return ProblemDetail.badRequest(\"bad\"); }",
            "  @Get(\"/response\")",
            "  public Response<ProblemDetail> resp() { return Response.problem(ProblemDetail.conflict(\"dup\")); }",
            "  @Post(\"/echo\")",
            "  public ProblemDetail echo(@Body ProblemDetail body) { return body; }",
            "  @ExceptionHandler",
            "  public ProblemDetail onIllegal(IllegalArgumentException ex) {",
            "    return ProblemDetail.unprocessableEntity(ex.getMessage());",
            "  }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(globalHandlers, controller);

    assertThat(compilation).succeeded();

    assertThat(compilation)
        .generatedSourceFile("io.kestrel.generated.KestrelGeneratedExceptionMapper")
        .contentsAsUtf8String()
        .contains("res.problem(handler0.onNotFound(ex));");

    var provider =
        assertThat(compilation)
            .generatedSourceFile("com.example.ProblemController_RouteProvider")
            .contentsAsUtf8String();
    provider.contains("res.problem(controller.direct());");
    provider.contains("res.send(kestrelResponse.body(), ProblemDetail.codec());");
    provider.contains("var kestrelParam_body = req.body(ProblemDetail.codec());");
    provider.contains("res.problem(controller.onIllegal(ex));");
  }
}
