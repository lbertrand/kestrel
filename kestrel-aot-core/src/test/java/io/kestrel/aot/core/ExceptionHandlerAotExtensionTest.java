package io.kestrel.aot.core;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;

import java.io.File;
import java.util.Arrays;
import java.util.stream.Collectors;
import javax.tools.JavaFileObject;
import javax.tools.StandardLocation;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

class ExceptionHandlerAotExtensionTest {

  private Iterable<File> getTestClasspath() {
    return Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
        .map(File::new)
        .collect(Collectors.toList());
  }

  @Test
  void shouldGenerateSwitchWithSpecificSubtypeBeforeSuperclass() {
    JavaFileObject handlerClass =
        JavaFileObjects.forSourceLines(
            "com.example.HierarchyHandlers",
            "package com.example;",
            "import io.kestrel.aot.annotations.ExceptionHandler;",
            "public class HierarchyHandlers {",
            "  @ExceptionHandler(status = 500)",
            "  public String onRuntime(RuntimeException ex) { return \"runtime:\" + ex.getMessage(); }",
            "  @ExceptionHandler(status = 400)",
            "  public String onIllegal(IllegalArgumentException ex) { return \"illegal:\" + ex.getMessage(); }",
            "  @ExceptionHandler(status = 422)",
            "  public String onNumber(NumberFormatException ex) { return \"number:\" + ex.getMessage(); }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(handlerClass);

    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedFile(
            StandardLocation.CLASS_OUTPUT, "META-INF/services/io.kestrel.ExceptionMapper")
        .contentsAsUtf8String()
        .contains("io.kestrel.generated.KestrelGeneratedExceptionMapper");

    var generated =
        assertThat(compilation)
            .generatedSourceFile("io.kestrel.generated.KestrelGeneratedExceptionMapper");
    generated.contentsAsUtf8String().contains("switch (throwable)");
    generated
        .contentsAsUtf8String()
        .contains("case NumberFormatException ex -> {\n" + "        res.status(422);");

    // Verify subclass appears before superclass even though declared in reverse order
    generated
        .contentsAsUtf8String()
        .matches(
            "(?s).*case NumberFormatException ex ->.*case IllegalArgumentException ex ->.*case RuntimeException ex ->.*default ->.*");
  }

  @Test
  void shouldSupportVoidHandlersWithAndWithoutKestrelResponseAcrossMultipleClasses() {
    JavaFileObject first =
        JavaFileObjects.forSourceLines(
            "com.example.AlphaHandlers",
            "package com.example;",
            "import io.kestrel.KestrelRequest;",
            "import io.kestrel.KestrelResponse;",
            "import io.kestrel.aot.annotations.ExceptionHandler;",
            "public class AlphaHandlers {",
            "  @ExceptionHandler",
            "  public void onIllegalState(KestrelRequest req, IllegalStateException ex, KestrelResponse res) {",
            "    res.status(409).send(\"conflict\");",
            "  }",
            "  @ExceptionHandler(status = 204)",
            "  public void onUnsupported(UnsupportedOperationException ex) {}",
            "}");

    JavaFileObject second =
        JavaFileObjects.forSourceLines(
            "com.example.BetaHandlers",
            "package com.example;",
            "import io.kestrel.aot.annotations.ExceptionHandler;",
            "public class BetaHandlers {",
            "  @ExceptionHandler(status = 403)",
            "  public void onSecurity(SecurityException ex) {}",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(first, second);

    assertThat(compilation).succeeded();
    var generated =
        assertThat(compilation)
            .generatedSourceFile("io.kestrel.generated.KestrelGeneratedExceptionMapper");
    generated.contentsAsUtf8String().contains("handler0.onIllegalState(req, ex, res);");
    generated.contentsAsUtf8String().contains("res.noContent();");
    generated.contentsAsUtf8String().contains("res.status(403);\n        res.send(\"\");");
  }

  @Test
  void shouldOmitDefaultWhenCatchAllThrowableHandlerPresent() {
    JavaFileObject handler =
        JavaFileObjects.forSourceLines(
            "com.example.CatchAllHandler",
            "package com.example;",
            "import io.kestrel.aot.annotations.ExceptionHandler;",
            "public class CatchAllHandler {",
            "  @ExceptionHandler(status = 500)",
            "  public String onAny(Throwable ex) { return \"fallback\"; }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(handler);

    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("io.kestrel.generated.KestrelGeneratedExceptionMapper")
        .contentsAsUtf8String()
        .doesNotContain("default ->");
  }

  @Test
  void shouldSupportResponseReturnTypesInExceptionHandlers() {
    JavaFileObject handler =
        JavaFileObjects.forSourceLines(
            "com.example.ResponseExceptionHandlers",
            "package com.example;",
            "import io.kestrel.Response;",
            "import io.kestrel.aot.annotations.ExceptionHandler;",
            "public class ResponseExceptionHandlers {",
            "  @ExceptionHandler",
            "  public Response<String> onIllegalArgument(IllegalArgumentException ex) {",
            "    return Response.status(400).header(\"X-Error\", \"bad\").body(ex.getMessage());",
            "  }",
            "  @ExceptionHandler",
            "  public Response<Void> onIllegalState(IllegalStateException ex) {",
            "    return Response.status(409).header(\"X-Conflict\", \"true\").build();",
            "  }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(handler);

    assertThat(compilation).succeeded();
    var generated =
        assertThat(compilation)
            .generatedSourceFile("io.kestrel.generated.KestrelGeneratedExceptionMapper")
            .contentsAsUtf8String();
    generated.contains("var kestrelResponse = handler0.onIllegalArgument(ex);");
    generated.contains("res.status(kestrelResponse.status());");
    generated.contains("kestrelResponse.allHeaders().forEach(");
    generated.contains("if (kestrelResponse.body() != null)");
    generated.contains("res.send(String.valueOf(kestrelResponse.body()));");
    generated.contains("res.send();");
    generated.contains("Response<?> kestrelResponse = handler0.onIllegalState(ex);");
  }

  @Test
  void shouldFailValidationOnInvalidSignaturesAndDuplicates() {
    Compilation missingParam =
        compileSingle(
            "com.example.MissingParamHandler",
            "package com.example;",
            "import io.kestrel.aot.annotations.ExceptionHandler;",
            "public class MissingParamHandler {",
            "  @ExceptionHandler public String handle() { return \"x\"; }",
            "}");
    assertThat(missingParam).failed();
    assertThat(missingParam).hadErrorContaining("must declare a Throwable parameter");

    Compilation multipleThrowable =
        compileSingle(
            "com.example.TwoThrowableHandler",
            "package com.example;",
            "import io.kestrel.aot.annotations.ExceptionHandler;",
            "public class TwoThrowableHandler {",
            "  @ExceptionHandler public String handle(RuntimeException a, IllegalStateException b) { return \"x\"; }",
            "}");
    assertThat(multipleThrowable).failed();
    assertThat(multipleThrowable).hadErrorContaining("only one Throwable parameter");

    Compilation unsupportedParam =
        compileSingle(
            "com.example.BadParamHandler",
            "package com.example;",
            "import io.kestrel.aot.annotations.ExceptionHandler;",
            "public class BadParamHandler {",
            "  @ExceptionHandler public String handle(RuntimeException a, String s) { return s; }",
            "}");
    assertThat(unsupportedParam).failed();
    assertThat(unsupportedParam).hadErrorContaining("Unsupported parameter type");

    Compilation nonVoidWithResponse =
        compileSingle(
            "com.example.NonVoidWithResponseHandler",
            "package com.example;",
            "import io.kestrel.KestrelResponse;",
            "import io.kestrel.aot.annotations.ExceptionHandler;",
            "public class NonVoidWithResponseHandler {",
            "  @ExceptionHandler public String handle(RuntimeException a, KestrelResponse res) { return \"x\"; }",
            "}");
    assertThat(nonVoidWithResponse).failed();
    assertThat(nonVoidWithResponse).hadErrorContaining("must return void");

    Compilation duplicate =
        compileSingle(
            "com.example.DuplicateHandler",
            "package com.example;",
            "import io.kestrel.aot.annotations.ExceptionHandler;",
            "public class DuplicateHandler {",
            "  @ExceptionHandler public String one(IllegalStateException a) { return \"1\"; }",
            "  @ExceptionHandler public String two(IllegalStateException b) { return \"2\"; }",
            "}");
    assertThat(duplicate).failed();
    assertThat(duplicate).hadErrorContaining("Duplicate @ExceptionHandler");

    Compilation packagePrivateMethod =
        compileSingle(
            "com.example.PrivateMethodHandler",
            "package com.example;",
            "import io.kestrel.aot.annotations.ExceptionHandler;",
            "public class PrivateMethodHandler {",
            "  @ExceptionHandler String handle(IllegalStateException a) { return \"1\"; }",
            "}");
    assertThat(packagePrivateMethod).failed();
    assertThat(packagePrivateMethod).hadErrorContaining("@ExceptionHandler method must be public");

    Compilation nonPublicClass =
        compileSingle(
            "com.example.PackageClassHandler",
            "package com.example;",
            "import io.kestrel.aot.annotations.ExceptionHandler;",
            "class PackageClassHandler {",
            "  @ExceptionHandler public String handle(IllegalStateException a) { return \"1\"; }",
            "}");
    assertThat(nonPublicClass).failed();
    assertThat(nonPublicClass).hadErrorContaining("must be public and concrete");

    Compilation abstractClass =
        compileSingle(
            "com.example.AbstractClassHandler",
            "package com.example;",
            "import io.kestrel.aot.annotations.ExceptionHandler;",
            "public abstract class AbstractClassHandler {",
            "  @ExceptionHandler public String handle(IllegalStateException a) { return \"1\"; }",
            "}");
    assertThat(abstractClass).failed();
    assertThat(abstractClass).hadErrorContaining("must be public and concrete");

    Compilation innerClass =
        compileSingle(
            "com.example.OuterHandler",
            "package com.example;",
            "import io.kestrel.aot.annotations.ExceptionHandler;",
            "public class OuterHandler {",
            "  public class InnerHandler {",
            "    @ExceptionHandler public String handle(IllegalStateException a) { return \"1\"; }",
            "  }",
            "}");
    assertThat(innerClass).failed();
    assertThat(innerClass).hadErrorContaining("@ExceptionHandler nested class must be static");
  }

  private Compilation compileSingle(String className, String... lines) {
    return javac()
        .withProcessors(new KestrelAotProcessor())
        .withClasspath(getTestClasspath())
        .compile(JavaFileObjects.forSourceLines(className, lines));
  }
}
