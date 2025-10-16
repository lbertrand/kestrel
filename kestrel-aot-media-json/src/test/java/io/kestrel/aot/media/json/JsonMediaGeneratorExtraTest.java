package io.kestrel.aot.media.json;

import static com.google.testing.compile.Compiler.javac;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.stream.Collectors;
import javax.annotation.processing.ProcessingEnvironment;
import javax.tools.JavaFileObject;

import io.kestrel.aot.KestrelAotProcessor;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.CompilationSubject;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class JsonMediaGeneratorExtraTest {

  @Test
  void testSupportsWithOtherAnnotation() {
    JsonMediaGenerator generator = new JsonMediaGenerator();
    ProcessingEnvironment env = Mockito.mock(ProcessingEnvironment.class);
    generator.init(env);

    org.assertj.core.api.Assertions.assertThat(generator.supports(null, Collections.emptyList()))
        .isFalse();
  }

  @Test
  void shouldSupportCustomMetaAnnotation() {
    JavaFileObject customAnno =
        JavaFileObjects.forSourceLines(
            "com.example.CustomJson",
            "package com.example;",
            "import io.kestrel.aot.annotations.MediaMarker;",
            "import java.lang.annotation.*;",
            "@MediaMarker",
            "@Retention(RetentionPolicy.SOURCE)",
            "public @interface CustomJson {}");

    JavaFileObject controller =
        JavaFileObjects.forSourceLines(
            "com.example.CustomController",
            "package com.example;",
            "import io.kestrel.aot.annotations.*;",
            "import com.example.CustomJson;",
            "public class CustomController {",
            "  @Get(\"/\") @CustomJson public String get() { return \"\"; }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(
                Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
                    .map(File::new)
                    .collect(Collectors.toList()))
            .compile(customAnno, controller);

    CompilationSubject.assertThat(compilation).succeeded();
    // This verifies JsonMediaGenerator claimed support via meta-annotation
    CompilationSubject.assertThat(compilation)
        .generatedSourceFile("com.example.CustomController_RouteProvider")
        .contentsAsUtf8String()
        .contains("MimeTypes.APPLICATION_JSON");
  }

  @Test
  void shouldSupportRawCollections() {
    JavaFileObject controller =
        JavaFileObjects.forSourceLines(
            "com.example.RawController",
            "package com.example;",
            "import io.kestrel.aot.annotations.*;",
            "import io.kestrel.json.Json;",
            "import java.util.List;",
            "import java.util.Map;",
            "public class RawController {",
            "  @Get(\"/list\") @Json public List getList() { return null; }",
            "  @Get(\"/map\") @Json public Map getMap() { return null; }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(
                Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
                    .map(File::new)
                    .collect(Collectors.toList()))
            .compile(controller);

    CompilationSubject.assertThat(compilation).succeeded();
    CompilationSubject.assertThat(compilation)
        .generatedSourceFile("com.example.RawController_RouteProvider")
        .contentsAsUtf8String()
        .contains("List.class");
    CompilationSubject.assertThat(compilation)
        .generatedSourceFile("com.example.RawController_RouteProvider")
        .contentsAsUtf8String()
        .contains("Map.class");
  }

  @Test
  void shouldGenerateMapAndSetConstruction() {
    JavaFileObject controller =
        JavaFileObjects.forSourceLines(
            "com.example.MapSetController",
            "package com.example;",
            "import io.kestrel.aot.annotations.*;",
            "import io.kestrel.json.Json;",
            "import java.util.*;",
            "public class MapSetController {",
            "  @Post(\"/map\") @Json public Map<String, String> map(@Body Set<String> set) { return null; }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(
                Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
                    .map(File::new)
                    .collect(Collectors.toList()))
            .compile(controller);

    CompilationSubject.assertThat(compilation).succeeded();

    CompilationSubject.assertThat(compilation)
        .generatedSourceFile("com.example.MapSetController_RouteProvider")
        .contentsAsUtf8String()
        .contains("Types.mapOf(String.class)");

    CompilationSubject.assertThat(compilation)
        .generatedSourceFile("com.example.MapSetController_RouteProvider")
        .contentsAsUtf8String()
        .contains("Types.setOf(String.class)");
  }
}
