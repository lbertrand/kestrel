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

class ScopedExceptionHandlerAotTest {

  private Iterable<File> getTestClasspath() {
    return Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
        .map(File::new)
        .collect(Collectors.toList());
  }

  @Test
  void shouldGenerateControllerScopedSwitchWithoutGlobalMapper() {
    JavaFileObject controller =
        JavaFileObjects.forSourceLines(
            "com.example.ScopedController",
            "package com.example;",
            "import io.kestrel.aot.annotations.ExceptionHandler;",
            "import io.kestrel.aot.annotations.Get;",
            "import io.kestrel.aot.annotations.Path;",
            "@Path(\"/scoped\")",
            "public class ScopedController {",
            "  @Get(\"/fail\")",
            "  public String fail() { throw new IllegalArgumentException(\"bad\"); }",
            "  @ExceptionHandler(status = 410)",
            "  public String onIllegal(IllegalArgumentException ex) {",
            "    return \"scoped:\" + ex.getMessage();",
            "  }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(controller);

    assertThat(compilation).succeeded();

    var generated =
        assertThat(compilation)
            .generatedSourceFile("com.example.ScopedController_RouteProvider")
            .contentsAsUtf8String();
    generated.contains("handleControllerException(controller, kestrelThrown, req, res)");
    generated.contains("rethrowUnhandled(kestrelThrown)");
    generated.contains("case IllegalArgumentException ex ->");
    generated.contains("res.status(410);");
    generated.contains("res.send(String.valueOf(controller.onIllegal(ex)));");
    generated.contains("default -> {");
  }

  @Test
  void shouldAllowScopedOverrideAlongsideGlobalHandlerAndMultipleControllers() {
    JavaFileObject globalHandlers =
        JavaFileObjects.forSourceLines(
            "com.example.GlobalHandlers",
            "package com.example;",
            "import io.kestrel.aot.annotations.ExceptionHandler;",
            "public class GlobalHandlers {",
            "  @ExceptionHandler(status = 400)",
            "  public String onGlobalIllegal(IllegalArgumentException ex) {",
            "    return \"global:\" + ex.getMessage();",
            "  }",
            "}");

    JavaFileObject firstController =
        JavaFileObjects.forSourceLines(
            "com.example.FirstController",
            "package com.example;",
            "import io.kestrel.aot.annotations.ExceptionHandler;",
            "import io.kestrel.aot.annotations.Get;",
            "public class FirstController {",
            "  @Get(\"/first\")",
            "  public String first() { return \"ok\"; }",
            "  @ExceptionHandler(status = 410)",
            "  public String onIllegal(IllegalArgumentException ex) {",
            "    return \"first:\" + ex.getMessage();",
            "  }",
            "}");

    JavaFileObject secondController =
        JavaFileObjects.forSourceLines(
            "com.example.SecondController",
            "package com.example;",
            "import io.kestrel.KestrelResponse;",
            "import io.kestrel.Response;",
            "import io.kestrel.aot.annotations.ExceptionHandler;",
            "import io.kestrel.aot.annotations.Get;",
            "import io.kestrel.aot.annotations.Path;",
            "@Path(\"/second\")",
            "public class SecondController {",
            "  @Get",
            "  public String second() { return \"ok\"; }",
            "  @ExceptionHandler",
            "  public Response<String> onIllegal(IllegalArgumentException ex) {",
            "    return Response.status(422).body(\"second:\" + ex.getMessage());",
            "  }",
            "  @ExceptionHandler(status = 204)",
            "  public void onUnsupported(UnsupportedOperationException ex) {}",
            "  @ExceptionHandler",
            "  public void onState(IllegalStateException ex, KestrelResponse res) {",
            "    res.status(409).send(\"conflict\");",
            "  }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(globalHandlers, firstController, secondController);

    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("io.kestrel.generated.KestrelGeneratedExceptionMapper")
        .contentsAsUtf8String()
        .contains("handler0.onGlobalIllegal(ex)");
    assertThat(compilation)
        .generatedSourceFile("com.example.FirstController_RouteProvider")
        .contentsAsUtf8String()
        .contains("controller.onIllegal(ex)");
    assertThat(compilation)
        .generatedSourceFile("com.example.SecondController_RouteProvider")
        .contentsAsUtf8String()
        .contains("res.noContent();");
  }

  @Test
  void shouldFailValidationOnDuplicateOrInvalidScopedHandlers() {
    Compilation duplicateInSameController =
        compileSingle(
            "com.example.DupScopedController",
            "package com.example;",
            "import io.kestrel.aot.annotations.ExceptionHandler;",
            "import io.kestrel.aot.annotations.Get;",
            "import io.kestrel.aot.annotations.Path;",
            "@Path(\"/dup\")",
            "public class DupScopedController {",
            "  @Get public String ok() { return \"ok\"; }",
            "  @ExceptionHandler public String one(IllegalStateException ex) { return \"1\"; }",
            "  @ExceptionHandler public String two(IllegalStateException ex) { return \"2\"; }",
            "}");
    assertThat(duplicateInSameController).failed();
    assertThat(duplicateInSameController).hadErrorContaining("Duplicate scoped @ExceptionHandler");

    Compilation invalidParamInController =
        compileSingle(
            "com.example.BadScopedController",
            "package com.example;",
            "import io.kestrel.aot.annotations.ExceptionHandler;",
            "import io.kestrel.aot.annotations.Get;",
            "import io.kestrel.aot.annotations.Path;",
            "@Path(\"/bad\")",
            "public class BadScopedController {",
            "  @Get public String ok() { return \"ok\"; }",
            "  @ExceptionHandler public String bad(String notThrowable) { return notThrowable; }",
            "}");
    assertThat(invalidParamInController).failed();
    assertThat(invalidParamInController).hadErrorContaining("Unsupported parameter type");

    Compilation privateScopedMethod =
        compileSingle(
            "com.example.PrivateScopedController",
            "package com.example;",
            "import io.kestrel.aot.annotations.ExceptionHandler;",
            "import io.kestrel.aot.annotations.Get;",
            "import io.kestrel.aot.annotations.Path;",
            "@Path(\"/priv\")",
            "public class PrivateScopedController {",
            "  @Get public String ok() { return \"ok\"; }",
            "  @ExceptionHandler String bad(IllegalStateException ex) { return \"x\"; }",
            "}");
    assertThat(privateScopedMethod).failed();
    assertThat(privateScopedMethod).hadErrorContaining("@ExceptionHandler method must be public");
  }

  private Compilation compileSingle(String className, String... lines) {
    return javac()
        .withProcessors(new KestrelAotProcessor())
        .withClasspath(getTestClasspath())
        .compile(JavaFileObjects.forSourceLines(className, lines));
  }
}
