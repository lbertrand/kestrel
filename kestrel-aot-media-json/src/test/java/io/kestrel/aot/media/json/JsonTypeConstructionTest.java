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

class JsonTypeConstructionTest {

  private Iterable<File> getTestClasspath() {
    return Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
        .map(File::new)
        .collect(Collectors.toList());
  }

  @Test
  void shouldSupportMaps() {
    JavaFileObject controller =
        JavaFileObjects.forSourceLines(
            "com.example.MapController",
            "package com.example;",
            "import io.kestrel.aot.annotations.*;",
            "import io.kestrel.json.Json;",
            "import java.util.Map;",
            "public class MapController {",
            "  @Get(\"/map\") @Json",
            "  public Map<String, Integer> getMap() { return null; }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(controller);

    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("com.example.MapController_RouteProvider")
        .contentsAsUtf8String()
        .contains("JsonTypes.mapOf(Integer.class)");
  }

  @Test
  void shouldSupportCustomParameterizedTypes() {
    JavaFileObject result =
        JavaFileObjects.forSourceLines(
            "com.example.Result",
            "package com.example;",
            "public class Result<T> { public T data; }");

    JavaFileObject controller =
        JavaFileObjects.forSourceLines(
            "com.example.GenericController",
            "package com.example;",
            "import io.kestrel.aot.annotations.*;",
            "import io.kestrel.json.Json;",
            "public class GenericController {",
            "  @Get(\"/generic\") @Json",
            "  public Result<String> getGeneric() { return null; }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(result, controller);

    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("com.example.GenericController_RouteProvider")
        .contentsAsUtf8String()
        .contains("JsonTypes.parameterized(Result.class, String.class)");
  }

  @Test
  void shouldSupportNestedParameterizedTypes() {
    JavaFileObject controller =
        JavaFileObjects.forSourceLines(
            "com.example.NestedController",
            "package com.example;",
            "import io.kestrel.aot.annotations.*;",
            "import io.kestrel.json.Json;",
            "import java.util.*;",
            "public class NestedController {",
            "  @Get(\"/nested\") @Json",
            "  public List<Map<String, List<Integer>>> getNested() { return null; }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(controller);

    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("com.example.NestedController_RouteProvider")
        .contentsAsUtf8String()
        .contains("JsonTypes.listOf(JsonTypes.mapOf(JsonTypes.listOf(Integer.class)))");
  }

  @Test
  void shouldSupportSets() {
    JavaFileObject controller =
        JavaFileObjects.forSourceLines(
            "com.example.SetController",
            "package com.example;",
            "import io.kestrel.aot.annotations.*;",
            "import io.kestrel.json.Json;",
            "import java.util.Set;",
            "public class SetController {",
            "  @Get(\"/set\") @Json",
            "  public Set<String> getSet() { return null; }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(controller);

    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("com.example.SetController_RouteProvider")
        .contentsAsUtf8String()
        .contains("JsonTypes.setOf(String.class)");
  }

  @Test
  void shouldSupportArrays() {
    JavaFileObject controller =
        JavaFileObjects.forSourceLines(
            "com.example.ArrayController",
            "package com.example;",
            "import io.kestrel.aot.annotations.*;",
            "import io.kestrel.json.Json;",
            "public class ArrayController {",
            "  @Get(\"/array\") @Json",
            "  public String[] getArray() { return new String[0]; }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(controller);

    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("com.example.ArrayController_RouteProvider")
        .contentsAsUtf8String()
        .contains("JsonTypes.arrayOf(String.class)");
  }
}
