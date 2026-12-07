package io.kestrel.aot.media.json;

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

class JsonRouteGenerationTest {

  private Iterable<File> getTestClasspath() {
    return Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
        .map(File::new)
        .collect(Collectors.toList());
  }

  @Test
  void shouldGenerateJsonSerializationCode() {
    JavaFileObject controller =
        JavaFileObjects.forSourceLines(
            "com.example.JsonController",
            "package com.example;",
            "import io.kestrel.aot.annotations.*;",
            "import io.kestrel.json.Json;",
            "import java.util.List;",
            "public class JsonController {",
            "  @Post(\"/list\")",
            "  @Json",
            "  public List<String> create(@Body List<String> input) { return input; }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(controller);

    assertThat(compilation).succeeded();

    assertThat(compilation)
        .generatedSourceFile("com.example.JsonController_RouteProvider")
        .contentsAsUtf8String()
        .contains(
            "private static final MediaCodec<List<String>> LIST_STRING_ADAPTER ="
                + " JsonCodec.of(JsonTypes.listOf(String.class))");

    assertThat(compilation)
        .generatedSourceFile("com.example.JsonController_RouteProvider")
        .contentsAsUtf8String()
        .contains("req.body(LIST_STRING_ADAPTER)");

    assertThat(compilation)
        .generatedSourceFile("com.example.JsonController_RouteProvider")
        .contentsAsUtf8String()
        .contains("res.send(controller.create(kestrelParam_input), LIST_STRING_ADAPTER)");

    assertThat(compilation)
        .generatedSourceFile("com.example.JsonController_RouteProvider")
        .contentsAsUtf8String()
        .doesNotContain("io.avaje");
  }
}
