package io.kestrel.aot.media.json.extension;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;

import java.io.File;
import java.util.Arrays;
import java.util.stream.Collectors;
import javax.tools.JavaFileObject;

import io.kestrel.aot.KestrelAotProcessor;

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
}
