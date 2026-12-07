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

class JsonAotValidationExtensionTest {

  private Iterable<File> getTestClasspath() {
    return Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
        .map(File::new)
        .collect(Collectors.toList());
  }

  @Test
  void shouldAutoImportPojosWhenRouteIsJson() {
    JavaFileObject dto =
        JavaFileObjects.forSourceLines(
            "com.example.ValidDto",
            "package com.example;",
            "public class ValidDto { public String name; }");

    JavaFileObject controller =
        JavaFileObjects.forSourceLines(
            "com.example.ValidController",
            "package com.example;",
            "import io.kestrel.aot.annotations.*;",
            "import io.kestrel.json.Json;",
            "import java.util.List;",
            "public class ValidController {",
            "  @Get(\"/json\") @Json",
            "  public List<ValidDto> getJson() { return null; }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(dto, controller);

    assertThat(compilation).succeeded();

    assertThat(compilation)
        .generatedSourceFile("io.kestrel.generated.AvajeJsonImports")
        .contentsAsUtf8String()
        .contains("@Json.Import({com.example.ValidDto.class})");
  }

  @Test
  void shouldSupportRecords() {
    JavaFileObject dto =
        JavaFileObjects.forSourceLines(
            "com.example.RecordDto",
            "package com.example;",
            "public record RecordDto(String name) { }");

    JavaFileObject controller =
        JavaFileObjects.forSourceLines(
            "com.example.RecordController",
            "package com.example;",
            "import io.kestrel.aot.annotations.*;",
            "import io.kestrel.json.Json;",
            "public class RecordController {",
            "  @Get(\"/json\") @Json",
            "  public RecordDto getJson() { return null; }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(dto, controller);

    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("io.kestrel.generated.AvajeJsonImports")
        .contentsAsUtf8String()
        .contains("@Json.Import({com.example.RecordDto.class})");
  }

  @Test
  void shouldSupportJsonOnClassLevelWithoutImportingController() {
    JavaFileObject controller =
        JavaFileObjects.forSourceLines(
            "com.example.ClassJsonController",
            "package com.example;",
            "import io.kestrel.aot.annotations.*;",
            "import io.kestrel.json.Json;",
            "@Json",
            "public class ClassJsonController {",
            "  @Post(\"/json\")",
            "  public MyData post(@Body MyData data) { return data; }",
            "}");

    JavaFileObject data =
        JavaFileObjects.forSourceLines(
            "com.example.MyData", "package com.example;", "public class MyData {}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(controller, data);

    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("io.kestrel.generated.AvajeJsonImports")
        .contentsAsUtf8String()
        .contains("@Json.Import({com.example.MyData.class})");
    assertThat(compilation)
        .generatedSourceFile("io.kestrel.generated.AvajeJsonImports")
        .contentsAsUtf8String()
        .doesNotContain("ClassJsonController");
  }

  @Test
  void shouldImportStandaloneJsonDtosAndNestedRecords() {
    JavaFileObject app =
        JavaFileObjects.forSourceLines(
            "com.example.StandaloneApp",
            "package com.example;",
            "import io.kestrel.json.Json;",
            "public class StandaloneApp {",
            "  @Json public record NestedDto(String value) {}",
            "}");

    JavaFileObject standalone =
        JavaFileObjects.forSourceLines(
            "com.example.StandaloneDto",
            "package com.example;",
            "import io.kestrel.json.Json;",
            "@Json",
            "public record StandaloneDto(String id) {}");

    JavaFileObject pathController =
        JavaFileObjects.forSourceLines(
            "com.example.EmptyPathController",
            "package com.example;",
            "import io.kestrel.aot.annotations.Path;",
            "import io.kestrel.json.Json;",
            "@Path(\"/empty\") @Json",
            "public class EmptyPathController {}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(app, standalone, pathController);

    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("io.kestrel.generated.AvajeJsonImports")
        .contentsAsUtf8String()
        .contains(
            "@Json.Import({com.example.StandaloneApp.NestedDto.class,"
                + " com.example.StandaloneDto.class})");
  }
}
