package io.kestrel.aot.media.json.extension;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;

import java.io.File;
import java.util.Arrays;
import java.util.stream.Collectors;
import javax.tools.JavaFileObject;

import io.kestrel.aot.core.KestrelAotProcessor;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

class JsonExceptionHandlerTest {

  private Iterable<File> getTestClasspath() {
    return Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
        .map(File::new)
        .collect(Collectors.toList());
  }

  @Test
  void shouldGenerateJsonExceptionMapperAndAvajeImportsWithoutImportingHandlerClass() {
    JavaFileObject errorDto =
        JavaFileObjects.forSourceLines(
            "com.example.ErrorDto",
            "package com.example;",
            "public record ErrorDto(String message) {}");

    JavaFileObject notFoundEx =
        JavaFileObjects.forSourceLines(
            "com.example.MissingItemException",
            "package com.example;",
            "public class MissingItemException extends RuntimeException {",
            "  public MissingItemException(String message) { super(message); }",
            "}");

    JavaFileObject handlerClass =
        JavaFileObjects.forSourceLines(
            "com.example.GlobalJsonExceptionHandlers",
            "package com.example;",
            "import io.kestrel.aot.annotations.ExceptionHandler;",
            "import io.kestrel.json.Json;",
            "@Json",
            "public class GlobalJsonExceptionHandlers {",
            "  @ExceptionHandler(status = 404)",
            "  public ErrorDto onMissing(MissingItemException ex) {",
            "    return new ErrorDto(ex.getMessage());",
            "  }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(errorDto, notFoundEx, handlerClass);

    assertThat(compilation).succeeded();

    var imports =
        assertThat(compilation).generatedSourceFile("io.kestrel.generated.AvajeJsonImports");
    imports.contentsAsUtf8String().contains("@Json.Import({com.example.ErrorDto.class})");
    imports.contentsAsUtf8String().doesNotContain("GlobalJsonExceptionHandlers");

    var mapper =
        assertThat(compilation)
            .generatedSourceFile("io.kestrel.generated.KestrelGeneratedExceptionMapper");
    mapper.contentsAsUtf8String().doesNotContain("io.avaje");
    mapper
        .contentsAsUtf8String()
        .contains(
            "private static final MediaCodec<ErrorDto> ERROR_DTO_ADAPTER = JsonCodec.of(ErrorDto.class);");
    mapper.contentsAsUtf8String().contains("res.status(404);");
    mapper.contentsAsUtf8String().contains("res.send(handler0.onMissing(ex), ERROR_DTO_ADAPTER);");
  }

  @Test
  void shouldSupportJsonReturnTypeInControllerScopedExceptionHandler() {
    JavaFileObject errorDto =
        JavaFileObjects.forSourceLines(
            "com.example.ScopedErrorDto",
            "package com.example;",
            "public record ScopedErrorDto(String detail) {}");

    JavaFileObject controller =
        JavaFileObjects.forSourceLines(
            "com.example.JsonScopedController",
            "package com.example;",
            "import io.kestrel.aot.annotations.ExceptionHandler;",
            "import io.kestrel.aot.annotations.Get;",
            "import io.kestrel.aot.annotations.Path;",
            "import io.kestrel.json.Json;",
            "@Path(\"/json-scoped\")",
            "@Json",
            "public class JsonScopedController {",
            "  @Get public String ok() { return \"ok\"; }",
            "  @ExceptionHandler(status = 422)",
            "  public ScopedErrorDto onIllegal(IllegalArgumentException ex) {",
            "    return new ScopedErrorDto(ex.getMessage());",
            "  }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(errorDto, controller);

    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("io.kestrel.generated.AvajeJsonImports")
        .contentsAsUtf8String()
        .contains("com.example.ScopedErrorDto.class");
    var provider =
        assertThat(compilation)
            .generatedSourceFile("com.example.JsonScopedController_RouteProvider")
            .contentsAsUtf8String();
    provider.contains("SCOPED_ERROR_DTO_ADAPTER = JsonCodec.of(ScopedErrorDto.class);");
    provider.contains("res.send(controller.onIllegal(ex), SCOPED_ERROR_DTO_ADAPTER);");
  }

  @Test
  void shouldHandleProblemDetailWithoutAvajeConflictOnJsonAnnotatedClass() {
    JavaFileObject okDto =
        JavaFileObjects.forSourceLines(
            "com.example.OkDto", "package com.example;", "public record OkDto(String value) {}");

    JavaFileObject controller =
        JavaFileObjects.forSourceLines(
            "com.example.JsonWithProblemController",
            "package com.example;",
            "import io.kestrel.ProblemDetail;",
            "import io.kestrel.aot.annotations.ExceptionHandler;",
            "import io.kestrel.aot.annotations.Get;",
            "import io.kestrel.aot.annotations.Path;",
            "import io.kestrel.json.Json;",
            "@Path(\"/mix\")",
            "@Json",
            "public class JsonWithProblemController {",
            "  @Get public OkDto ok() { return new OkDto(\"hi\"); }",
            "  @ExceptionHandler",
            "  public ProblemDetail onIllegal(IllegalArgumentException ex) {",
            "    return ProblemDetail.badRequest(ex.getMessage());",
            "  }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(okDto, controller);

    assertThat(compilation).succeeded();
    var imports =
        assertThat(compilation)
            .generatedSourceFile("io.kestrel.generated.AvajeJsonImports")
            .contentsAsUtf8String();
    imports.contains("com.example.OkDto.class");
    imports.doesNotContain("ProblemDetail");
    assertThat(compilation)
        .generatedSourceFile("com.example.JsonWithProblemController_RouteProvider")
        .contentsAsUtf8String()
        .contains("res.problem(controller.onIllegal(ex));");
  }
}
