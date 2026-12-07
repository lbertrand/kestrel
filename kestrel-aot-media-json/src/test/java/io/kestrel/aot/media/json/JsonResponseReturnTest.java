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

class JsonResponseReturnTest {

  private Iterable<File> getTestClasspath() {
    return Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
        .map(File::new)
        .collect(Collectors.toList());
  }

  @Test
  void shouldUnwrapResponseTypesForRoutesExceptionHandlersAndAvajeImports() {
    JavaFileObject orderDto =
        JavaFileObjects.forSourceLines(
            "com.example.OrderDto", "package com.example;", "public record OrderDto(String id) {}");

    JavaFileObject errorDto =
        JavaFileObjects.forSourceLines(
            "com.example.ErrorDto",
            "package com.example;",
            "public record ErrorDto(String code) {}");

    JavaFileObject exceptionClass =
        JavaFileObjects.forSourceLines(
            "com.example.OrderFailedException",
            "package com.example;",
            "public class OrderFailedException extends RuntimeException {",
            "  public OrderFailedException(String message) { super(message); }",
            "}");

    JavaFileObject controller =
        JavaFileObjects.forSourceLines(
            "com.example.OrderController",
            "package com.example;",
            "import java.util.List;",
            "import io.kestrel.Response;",
            "import io.kestrel.aot.annotations.Get;",
            "import io.kestrel.aot.annotations.Post;",
            "import io.kestrel.json.Json;",
            "public class OrderController {",
            "  @Post(\"/orders\")",
            "  @Json",
            "  public Response<OrderDto> create() {",
            "    return Response.created(new OrderDto(\"1\"));",
            "  }",
            "  @Get(\"/orders\")",
            "  @Json",
            "  public Response<List<OrderDto>> list() {",
            "    return Response.ok(List.of(new OrderDto(\"1\")));",
            "  }",
            "  @Get(\"/orders/empty\")",
            "  @Json",
            "  public Response<Void> empty() {",
            "    return Response.noContent();",
            "  }",
            "  @Get(\"/orders/any\")",
            "  @Json",
            "  public Response<?> wildcard() {",
            "    return Response.status(202).build();",
            "  }",
            "}");

    JavaFileObject exceptionHandlers =
        JavaFileObjects.forSourceLines(
            "com.example.OrderExceptionHandlers",
            "package com.example;",
            "import io.kestrel.Response;",
            "import io.kestrel.aot.annotations.ExceptionHandler;",
            "import io.kestrel.json.Json;",
            "public class OrderExceptionHandlers {",
            "  @ExceptionHandler",
            "  @Json",
            "  public Response<ErrorDto> onFailed(OrderFailedException ex) {",
            "    return Response.badRequest(new ErrorDto(ex.getMessage()));",
            "  }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(orderDto, errorDto, exceptionClass, controller, exceptionHandlers);

    assertThat(compilation).succeeded();

    var imports =
        assertThat(compilation)
            .generatedSourceFile("io.kestrel.generated.AvajeJsonImports")
            .contentsAsUtf8String();
    imports.contains("@Json.Import({com.example.ErrorDto.class, com.example.OrderDto.class})");
    imports.doesNotContain("io.kestrel.Response");
    imports.doesNotContain("java.lang.Void");
    imports.doesNotContain("OrderController");
    imports.doesNotContain("OrderExceptionHandlers");

    var routeProvider =
        assertThat(compilation)
            .generatedSourceFile("com.example.OrderController_RouteProvider")
            .contentsAsUtf8String();
    routeProvider.doesNotContain("io.avaje");
    routeProvider.contains("MediaCodec<OrderDto>");
    routeProvider.contains("JsonCodec.of(OrderDto.class)");
    routeProvider.contains("MediaCodec<List<OrderDto>>");
    routeProvider.contains("JsonCodec.of(JsonTypes.listOf(OrderDto.class))");
    routeProvider.contains("res.status(kestrelResponse.status());");
    routeProvider.contains("kestrelResponse.allHeaders().forEach(");
    routeProvider.contains("if (kestrelResponse.body() != null)");
    routeProvider.contains("res.send(kestrelResponse.body(), ORDER_DTO_ADAPTER);");
    routeProvider.contains("res.send(kestrelResponse.body(), LIST_ORDER_DTO_ADAPTER);");
    routeProvider.contains("res.send();");

    var mapper =
        assertThat(compilation)
            .generatedSourceFile("io.kestrel.generated.KestrelGeneratedExceptionMapper")
            .contentsAsUtf8String();
    mapper.doesNotContain("io.avaje");
    mapper.contains("MediaCodec<ErrorDto>");
    mapper.contains("JsonCodec.of(ErrorDto.class)");
    mapper.contains("res.status(kestrelResponse.status());");
    mapper.contains("kestrelResponse.allHeaders().forEach(");
    mapper.contains("if (kestrelResponse.body() != null)");
    mapper.contains("res.send(kestrelResponse.body(), ERROR_DTO_ADAPTER);");
    mapper.contains("res.send();");
  }
}
