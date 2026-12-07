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

class RouteAnnotationExtensionTest {

  private Iterable<File> getTestClasspath() {
    return Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
        .map(File::new)
        .collect(Collectors.toList());
  }

  @Test
  void shouldSupportMultipleHttpVerbs() {
    JavaFileObject crudController =
        JavaFileObjects.forSourceLines(
            "com.example.CrudController",
            "package com.example;",
            "import io.kestrel.aot.annotations.*;",
            "public class CrudController {",
            "  @Get(\"/data\") public String read() { return \"\"; }",
            "  @Put(\"/data\") public String update() { return \"\"; }",
            "  @Delete(\"/data\") public String delete() { return \"\"; }",
            "  @Patch(\"/data\") public String patch() { return \"\"; }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(crudController);

    assertThat(compilation).succeeded();

    assertThat(compilation)
        .generatedSourceFile("com.example.CrudController_RouteProvider")
        .contentsAsUtf8String()
        .contains("router.get(\"/data\"");

    assertThat(compilation)
        .generatedSourceFile("com.example.CrudController_RouteProvider")
        .contentsAsUtf8String()
        .contains("router.put(\"/data\"");

    assertThat(compilation)
        .generatedSourceFile("com.example.CrudController_RouteProvider")
        .contentsAsUtf8String()
        .contains("router.delete(\"/data\"");

    assertThat(compilation)
        .generatedSourceFile("com.example.CrudController_RouteProvider")
        .contentsAsUtf8String()
        .contains("router.patch(\"/data\"");
  }

  @Test
  void shouldHandleClassLevelPathAndPrimitiveConversions() {
    JavaFileObject controller =
        JavaFileObjects.forSourceLines(
            "com.example.AdminController",
            "package com.example;",
            "import io.kestrel.aot.annotations.*;",
            "@Path(\"/admin\")",
            "public class AdminController {",
            "",
            "  @Delete(\"/session/{sid}\")",
            "  public void logout(",
            "      @PathParam(\"sid\") long sid, ",
            "      @Value(value = \"admin.timeout\", defaultValue = \"5000\") long timeout) {",
            "  }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(controller);

    assertThat(compilation).succeeded();

    assertThat(compilation)
        .generatedSourceFile("com.example.AdminController_RouteProvider")
        .contentsAsUtf8String()
        .contains("router.delete(\"/admin/session/{sid}\"");

    assertThat(compilation)
        .generatedSourceFile("com.example.AdminController_RouteProvider")
        .contentsAsUtf8String()
        .contains("var kestrelParam_timeout = config.getLong(\"admin.timeout\").orElse(5000L);");

    assertThat(compilation)
        .generatedSourceFile("com.example.AdminController_RouteProvider")
        .contentsAsUtf8String()
        .contains("controller.logout(kestrelParam_sid, kestrelParam_timeout);");

    assertThat(compilation)
        .generatedSourceFile("com.example.AdminController_RouteProvider")
        .contentsAsUtf8String()
        .contains("res.noContent();");
  }

  @Test
  void shouldFailWhenNoGeneratorFound() {
    JavaFileObject controller =
        JavaFileObjects.forSourceLines(
            "com.example.NoSupportController",
            "package com.example;",
            "import io.kestrel.aot.annotations.*;",
            "import java.util.Date;",
            "public class NoSupportController {",
            "  @Get(\"/date\")",
            "  public Date get() { return new Date(); }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(controller);

    assertThat(compilation).failed();
    assertThat(compilation).hadErrorContaining("No media support found for java.util.Date");
  }

  @Test
  void shouldHandlePrimitiveBody() {
    JavaFileObject controller =
        JavaFileObjects.forSourceLines(
            "com.example.PrimitiveController",
            "package com.example;",
            "import io.kestrel.aot.annotations.*;",
            "public class PrimitiveController {",
            "  @Post(\"/int\")",
            "  public void postInt(@Body int value) { }",
            "  @Post(\"/long\") public void postLong(@Body long l) { }",
            "  @Post(\"/double\") public void postDouble(@Body double d) { }",
            "  @Post(\"/boolean\") public void postBoolean(@Body boolean b) { }",
            "  @Post(\"/float\") public void postFloat(@Body float f) { }",
            "  @Post(\"/short\") public void postShort(@Body short s) { }",
            "  @Post(\"/byte\") public void postByte(@Body byte by) { }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(controller);

    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("com.example.PrimitiveController_RouteProvider")
        .contentsAsUtf8String()
        .contains("var kestrelParam_value = Integer.parseInt(req.body());");
    assertThat(compilation)
        .generatedSourceFile("com.example.PrimitiveController_RouteProvider")
        .contentsAsUtf8String()
        .contains("Long.parseLong(req.body())");
  }

  @Test
  void shouldFailWhenPathPlaceholdersMismatch() {
    JavaFileObject badController =
        JavaFileObjects.forSourceLines(
            "com.example.BadController",
            "package com.example;",
            "import io.kestrel.aot.annotations.*;",
            "public class BadController {",
            "  @Get(\"/users/{userId}\")",
            "  public String getUser(@PathParam(\"id\") String id) { return id; }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(badController);

    assertThat(compilation).failed();
    assertThat(compilation).hadErrorContaining("Path mismatch: [userId] vs [id]");
  }

  @Test
  void shouldHandleVoidWithKestrelResponseParam() {
    JavaFileObject controller =
        JavaFileObjects.forSourceLines(
            "com.example.ResponseController",
            "package com.example;",
            "import io.kestrel.aot.annotations.*;",
            "import io.kestrel.KestrelResponse;",
            "public class ResponseController {",
            "  @Get(\"/custom\")",
            "  public void custom(KestrelResponse res) { res.ok(\"manual\"); }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(controller);

    assertThat(compilation).succeeded();

    assertThat(compilation)
        .generatedSourceFile("com.example.ResponseController_RouteProvider")
        .contentsAsUtf8String()
        .contains("controller.custom(res);");
  }

  @Test
  void shouldHandleValueWithIntAndDefault() {
    JavaFileObject controller =
        JavaFileObjects.forSourceLines(
            "com.example.ValueController",
            "package com.example;",
            "import io.kestrel.aot.annotations.*;",
            "public class ValueController {",
            "  @Get(\"/v1\")",
            "  public void v1(@Value(\"v1\") int v1) { }",
            "  @Get(\"/v2\")",
            "  public void v2(@Value(value=\"v2\", defaultValue=\"42\") Integer v2) { }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(controller);

    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("com.example.ValueController_RouteProvider")
        .contentsAsUtf8String()
        .contains("var kestrelParam_v1 = config.getInt(\"v1\").orElse(0);");
    assertThat(compilation)
        .generatedSourceFile("com.example.ValueController_RouteProvider")
        .contentsAsUtf8String()
        .contains("var kestrelParam_v2 = config.getInt(\"v2\").orElse(42);");
  }

  @Test
  void shouldHandleStringBodyImplicitly() {
    JavaFileObject controller =
        JavaFileObjects.forSourceLines(
            "com.example.NoConsumesController",
            "package com.example;",
            "import io.kestrel.aot.annotations.*;",
            "public class NoConsumesController {",
            "  @Post(\"/items\")",
            "  public void create(@Body String body) { }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(controller);

    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("com.example.NoConsumesController_RouteProvider")
        .contentsAsUtf8String()
        .contains("var kestrelParam_body = req.body();");
  }

  @Test
  void shouldHandleResponseReturnTypes() {
    JavaFileObject controller =
        JavaFileObjects.forSourceLines(
            "com.example.ReturnResponseController",
            "package com.example;",
            "import io.kestrel.Response;",
            "import io.kestrel.aot.annotations.*;",
            "public class ReturnResponseController {",
            "  @Get(\"/text\")",
            "  public Response<String> text() { return Response.ok(\"hi\").header(\"X-Test\", \"1\"); }",
            "  @Get(\"/empty\")",
            "  public Response<Void> empty() { return Response.noContent(); }",
            "  @Get(\"/wildcard\")",
            "  public Response<?> wildcard() { return Response.status(202).build(); }",
            "  @SuppressWarnings(\"rawtypes\")",
            "  @Get(\"/raw\")",
            "  public Response raw() { return Response.noContent(); }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(controller);

    assertThat(compilation).succeeded();

    var provider =
        assertThat(compilation)
            .generatedSourceFile("com.example.ReturnResponseController_RouteProvider")
            .contentsAsUtf8String();
    provider.contains("var kestrelResponse = controller.text();");
    provider.contains("res.status(kestrelResponse.status());");
    provider.contains("kestrelResponse.allHeaders().forEach(");
    provider.contains("if (kestrelResponse.body() != null)");
    provider.contains("res.send(String.valueOf(kestrelResponse.body()));");
    provider.contains("res.send();");
    provider.contains("Response<?> kestrelResponse = controller.empty();");
    provider.contains("Response<?> kestrelResponse = controller.wildcard();");
    provider.contains("Response<?> kestrelResponse = controller.raw();");
  }

  @Test
  void shouldFailWhenResponseBodyHasNoMediaSupport() {
    JavaFileObject controller =
        JavaFileObjects.forSourceLines(
            "com.example.NoSupportResponseController",
            "package com.example;",
            "import io.kestrel.Response;",
            "import io.kestrel.aot.annotations.*;",
            "import java.util.Date;",
            "public class NoSupportResponseController {",
            "  @Get(\"/date\")",
            "  public Response<Date> get() { return Response.ok(new Date()); }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(controller);

    assertThat(compilation).failed();
    assertThat(compilation).hadErrorContaining("No media support found for java.util.Date");
  }
}
