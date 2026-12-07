package io.kestrel.aot.media.json;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.Set;
import java.util.stream.Collectors;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.TypeElement;
import javax.tools.JavaFileObject;

import io.kestrel.aot.core.KestrelAotProcessor;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

class JsonMediaGeneratorExtraTest {

  private Iterable<File> getTestClasspath() {
    return Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
        .map(File::new)
        .collect(Collectors.toList());
  }

  @Test
  void testSupportsWithOtherAnnotation() {
    JsonMediaGenerator generator = new JsonMediaGenerator();
    var runner =
        new AbstractProcessor() {
          @Override
          public Set<String> getSupportedAnnotationTypes() {
            return Set.of("*");
          }

          @Override
          public SourceVersion getSupportedSourceVersion() {
            return SourceVersion.latestSupported();
          }

          @Override
          public boolean process(
              Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
            if (roundEnv.processingOver()) {
              return false;
            }
            generator.init(processingEnv);
            TypeElement str = processingEnv.getElementUtils().getTypeElement("java.lang.String");
            assertThat(generator.supports(str.asType(), Collections.emptyList())).isFalse();
            return false;
          }
        };
    JavaFileObject dummy =
        JavaFileObjects.forSourceString("com.example.Dummy", "package com.example; class Dummy {}");
    assertThat(javac().withProcessors(runner).compile(dummy)).succeeded();
  }

  @Test
  void shouldNotClaimArbitraryCustomMediaMarkerAnnotation() {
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
            .withClasspath(getTestClasspath())
            .compile(customAnno, controller);

    assertThat(compilation).failed();
    assertThat(compilation).hadErrorContaining("No media support found");
  }

  @Test
  void shouldUnwrapArrayPageCursorPageAndCustomGenericWrappers() {
    JavaFileObject item =
        JavaFileObjects.forSourceLines(
            "com.example.ItemDto", "package com.example;", "public record ItemDto(String name) {}");
    JavaFileObject envelope =
        JavaFileObjects.forSourceLines(
            "com.example.Envelope",
            "package com.example;",
            "public record Envelope<T>(T payload) {}");
    JavaFileObject controller =
        JavaFileObjects.forSourceLines(
            "com.example.WrapperController",
            "package com.example;",
            "import io.kestrel.CursorPage;",
            "import io.kestrel.Page;",
            "import io.kestrel.aot.annotations.*;",
            "import io.kestrel.json.Json;",
            "@Path(\"/wrappers\")",
            "@Json",
            "public class WrapperController {",
            "  @Get(\"/arr\") public ItemDto[] arr() { return new ItemDto[0]; }",
            "  @Get(\"/page\") public Page<ItemDto> page() { return null; }",
            "  @Get(\"/cursor\") public CursorPage<ItemDto> cursor() { return null; }",
            "  @Get(\"/env\") public Envelope<ItemDto> env() { return null; }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(item, envelope, controller);

    assertThat(compilation).succeeded();
    var importsSource =
        assertThat(compilation)
            .generatedSourceFile("io.kestrel.generated.AvajeJsonImports")
            .contentsAsUtf8String();
    importsSource.contains("com.example.ItemDto.class");
    importsSource.contains("com.example.Envelope.class");
    importsSource.contains("@Generated(\"io.kestrel.aot\")");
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
            .withClasspath(getTestClasspath())
            .compile(controller);

    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("com.example.RawController_RouteProvider")
        .contentsAsUtf8String()
        .contains("JsonCodec.of(List.class)");
    assertThat(compilation)
        .generatedSourceFile("com.example.RawController_RouteProvider")
        .contentsAsUtf8String()
        .contains("JsonCodec.of(Map.class)");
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
            .withClasspath(getTestClasspath())
            .compile(controller);

    assertThat(compilation).succeeded();

    assertThat(compilation)
        .generatedSourceFile("com.example.MapSetController_RouteProvider")
        .contentsAsUtf8String()
        .contains("JsonTypes.mapOf(String.class)");

    assertThat(compilation)
        .generatedSourceFile("com.example.MapSetController_RouteProvider")
        .contentsAsUtf8String()
        .contains("JsonTypes.setOf(String.class)");
  }

  @Test
  void shouldNotClaimTextAnnotatedStringRoutes() {
    JavaFileObject controller =
        JavaFileObjects.forSourceLines(
            "com.example.TextController",
            "package com.example;",
            "import io.kestrel.aot.annotations.*;",
            "public class TextController {",
            "  @Post(\"/plain\") @Text public String plain(@Body @Text String input) { return input; }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(controller);

    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("com.example.TextController_RouteProvider")
        .contentsAsUtf8String()
        .contains("MimeTypes.TEXT_PLAIN");
  }
}
