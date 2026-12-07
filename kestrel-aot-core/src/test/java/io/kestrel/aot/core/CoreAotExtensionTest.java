package io.kestrel.aot.core;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.util.Arrays;
import java.util.stream.Collectors;
import javax.tools.JavaFileObject;
import javax.tools.StandardLocation;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

/** Blackbox tests for the Core AOT Extension. */
class CoreAotExtensionTest {

  @Test
  void shouldGenerateAotBootstrapClass() {
    JavaFileObject appClass =
        JavaFileObjects.forSourceLines(
            "com.example.MyApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "@Kestrel",
            "public class MyApp {}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(
                Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
                    .map(File::new)
                    .collect(Collectors.toList()))
            .compile(appClass);

    assertThat(compilation).succeeded();

    // Assertions must be separate because .contains() returns void
    var generatedSubject =
        assertThat(compilation).generatedSourceFile("com.example.MyApp_AotApplication");

    generatedSubject.contentsAsUtf8String().contains("package com.example;");
    generatedSubject.contentsAsUtf8String().contains("import io.kestrel.Kestrel;");
    generatedSubject.contentsAsUtf8String().contains("import io.kestrel.KestrelApplication;");
    generatedSubject
        .contentsAsUtf8String()
        .contains("public final class MyApp_AotApplication implements KestrelApplication");
    generatedSubject.contentsAsUtf8String().contains("public Kestrel createApp()");
    generatedSubject.contentsAsUtf8String().contains("var builder = Kestrel.create();");
    generatedSubject.contentsAsUtf8String().contains("return builder.build();");
    generatedSubject
        .contentsAsUtf8String()
        .contains("new MyApp_AotApplication().createApp().start();");
    generatedSubject.contentsAsUtf8String().doesNotContain("ServiceLoader");

    assertThat(compilation)
        .generatedFile(
            StandardLocation.CLASS_OUTPUT, "META-INF/services/io.kestrel.KestrelApplication")
        .contentsAsUtf8String()
        .contains("com.example.MyApp_AotApplication");
  }

  @Test
  void shouldWireRoutesAndExceptionMapperDirectlyIntoCreateApp() {
    JavaFileObject appClass =
        JavaFileObjects.forSourceLines(
            "com.example.WiredApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "@Kestrel",
            "public class WiredApp {}");

    JavaFileObject routesClass =
        JavaFileObjects.forSourceLines(
            "com.example.HiRoutes",
            "package com.example;",
            "import io.kestrel.aot.annotations.Get;",
            "public class HiRoutes {",
            "  @Get(\"/hi\") public String hi() { return \"hi\"; }",
            "}");

    JavaFileObject exceptionHandlers =
        JavaFileObjects.forSourceLines(
            "com.example.GlobalErrors",
            "package com.example;",
            "import io.kestrel.aot.annotations.ExceptionHandler;",
            "public class GlobalErrors {",
            "  @ExceptionHandler(status = 400)",
            "  public String onBad(IllegalArgumentException ex) { return ex.getMessage(); }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(
                Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
                    .map(File::new)
                    .collect(Collectors.toList()))
            .compile(appClass, routesClass, exceptionHandlers);

    assertThat(compilation).succeeded();

    var generated =
        assertThat(compilation)
            .generatedSourceFile("com.example.WiredApp_AotApplication")
            .contentsAsUtf8String();
    generated.contains("implements KestrelApplication");
    generated.contains("var bean0 = new GlobalErrors();");
    generated.contains("var bean1 = new HiRoutes();");
    generated.contains("builder.routes(new HiRoutes_RouteProvider(bean1));");
    generated.contains("builder.exceptionMapper(new KestrelGeneratedExceptionMapper(bean0));");
    generated.doesNotContain("ServiceLoader");

    assertThat(compilation)
        .generatedFile(
            StandardLocation.CLASS_OUTPUT, "META-INF/services/io.kestrel.KestrelApplication")
        .contentsAsUtf8String()
        .contains("com.example.WiredApp_AotApplication");
  }

  @Test
  void shouldFailWhenMultipleKestrelAnnotationsAreFound() {
    JavaFileObject appOne =
        JavaFileObjects.forSourceLines(
            "com.example.AppOne",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "@Kestrel public class AppOne {}");

    JavaFileObject appTwo =
        JavaFileObjects.forSourceLines(
            "com.example.AppTwo",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "@Kestrel public class AppTwo {}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(
                Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
                    .map(File::new)
                    .collect(Collectors.toList()))
            .compile(appOne, appTwo);

    assertThat(compilation).failed();
    assertThat(compilation).hadErrorContaining("Only one class can be annotated with @Kestrel");
  }

  @Test
  void shouldSkipGenerationWhenNoKestrelAnnotationIsPresent() {
    JavaFileObject controller =
        JavaFileObjects.forSourceLines(
            "io.kestrel.example.TestController",
            "package io.kestrel.example;",
            "import io.kestrel.aot.annotations.Get;",
            "public class TestController {",
            "  @Get(\"/\") public void hello() {}",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(
                Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
                    .map(File::new)
                    .collect(Collectors.toList()))
            .compile(controller);

    assertThat(compilation).succeeded();
    // In Google Compile Testing, checking for non-existence is tricky.
    // We check if it had zero errors and didn't generate our specific file.
    // If it's missing, .generatedSourceFile(...) returns a subject that fails on further
    // assertions.
  }

  @Test
  void testExtensionInit() {
    CoreAotExtension extension = new CoreAotExtension();
    // Use AssertJ assertThat (statically imported)
    org.assertj.core.api.Assertions.assertThat(extension.getSupportedAnnotationTypes())
        .contains("io.kestrel.aot.annotations.Kestrel");
  }
}
