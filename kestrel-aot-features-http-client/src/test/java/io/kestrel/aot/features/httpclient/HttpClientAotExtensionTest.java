package io.kestrel.aot.features.httpclient;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;

import javax.tools.JavaFileObject;

import io.kestrel.aot.core.KestrelAotProcessor;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

class HttpClientAotExtensionTest {

  private Compilation compileSources(JavaFileObject... sources) {
    return javac()
        .withOptions("-implicit:none")
        .withProcessors(new KestrelAotProcessor())
        .compile(sources);
  }

  @Test
  void generatesAndWiresDeclarativeHttpClientWithJsonAndConfigPrefix() throws Exception {
    JavaFileObject app =
        JavaFileObjects.forSourceLines(
            "com.example.ClientApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "@Kestrel public class ClientApp {}");

    JavaFileObject itemDto =
        JavaFileObjects.forSourceLines(
            "com.example.ItemDto",
            "package com.example;",
            "import io.kestrel.json.Json;",
            "@Json public record ItemDto(long id, String name) {}");

    JavaFileObject clientIface =
        JavaFileObjects.forSourceLines(
            "com.example.InventoryClient",
            "package com.example;",
            "import io.kestrel.aot.annotations.Body;",
            "import io.kestrel.aot.annotations.Delete;",
            "import io.kestrel.aot.annotations.Get;",
            "import io.kestrel.aot.annotations.HeaderParam;",
            "import io.kestrel.aot.annotations.Patch;",
            "import io.kestrel.aot.annotations.PathParam;",
            "import io.kestrel.aot.annotations.Post;",
            "import io.kestrel.aot.annotations.Put;",
            "import io.kestrel.aot.annotations.QueryParam;",
            "import io.kestrel.aot.httpclient.HttpClient;",
            "import io.kestrel.httpclient.HttpClientResponse;",
            "import io.kestrel.json.Json;",
            "import java.util.List;",
            "import java.util.Optional;",
            "@HttpClient(configPrefix = \"services.inventory\")",
            "public interface InventoryClient {",
            "  @Get(\"/items/{id}\") @Json Optional<ItemDto> find(@PathParam(\"id\") long id, @QueryParam(\"expand\") String expand);",
            "  @Get(\"/items\") @Json List<ItemDto> list();",
            "  @Post(\"/items\") @Json ItemDto create(@HeaderParam(\"X-Trace\") String trace, @Body ItemDto body);",
            "  @Put(\"/items/{id}\") @Json HttpClientResponse<ItemDto> replace(@PathParam(\"id\") long id, @Body ItemDto body);",
            "  @Patch(\"/items/{id}\") String patchRaw(@PathParam(\"id\") long id, @Body String body);",
            "  @Delete(\"/items/{id}\") void delete(@PathParam(\"id\") long id);",
            "  @Get(\"/ping\") Optional<String> ping();",
            "  @Get(\"/raw\") HttpClientResponse<String> raw();",
            "}");

    JavaFileObject routes =
        JavaFileObjects.forSourceLines(
            "com.example.OrderRoutes",
            "package com.example;",
            "import io.kestrel.aot.annotations.Get;",
            "import io.kestrel.aot.annotations.Path;",
            "@Path(\"/orders\")",
            "public class OrderRoutes {",
            "  private final InventoryClient inventory;",
            "  public OrderRoutes(InventoryClient inventory) { this.inventory = inventory; }",
            "  @Get public String ok() { return \"ok\"; }",
            "}");

    Compilation compilation = compileSources(app, itemDto, clientIface, routes);
    assertThat(compilation).succeeded();

    String implSource =
        compilation
            .generatedSourceFile("com.example.InventoryClient_HttpClientImpl")
            .orElseThrow()
            .getCharContent(false)
            .toString();
    assertThat(implSource)
        .contains("KestrelHttpClient.fromConfig(config, \"services.inventory\")")
        .contains("kestrelReq.sendOptional(")
        .contains("kestrelReq.send(")
        .contains("kestrelReq.exchange(")
        .contains("kestrelReq.sendOptionalString()")
        .contains("kestrelReq.send()");

    String appSource =
        compilation
            .generatedSourceFile("com.example.ClientApp_AotApplication")
            .orElseThrow()
            .getCharContent(false)
            .toString();
    assertThat(appSource)
        .contains("InventoryClient_HttpClientImpl")
        .contains("builder.addComponent(");
  }

  @Test
  void generatesBaseUrlClientAndRejectsInvalidDeclarations() {
    JavaFileObject baseUrlClient =
        JavaFileObjects.forSourceLines(
            "com.example.StaticClient",
            "package com.example;",
            "import io.kestrel.aot.annotations.Get;",
            "import io.kestrel.aot.httpclient.HttpClient;",
            "@HttpClient(baseUrl = \"https://api.example.com\")",
            "public interface StaticClient {",
            "  @Get(\"/health\") String health();",
            "}");

    Compilation ok = compileSources(baseUrlClient);
    assertThat(ok).succeeded();

    JavaFileObject notInterface =
        JavaFileObjects.forSourceLines(
            "com.example.NotAnInterface",
            "package com.example;",
            "import io.kestrel.aot.httpclient.HttpClient;",
            "@HttpClient(baseUrl = \"https://api.example.com\")",
            "public class NotAnInterface {}");
    assertThat(compileSources(notInterface)).failed();

    JavaFileObject bothAttrs =
        JavaFileObjects.forSourceLines(
            "com.example.BothAttrsClient",
            "package com.example;",
            "import io.kestrel.aot.httpclient.HttpClient;",
            "@HttpClient(baseUrl = \"https://a\", configPrefix = \"svc.a\")",
            "public interface BothAttrsClient {}");
    assertThat(compileSources(bothAttrs)).failed();

    JavaFileObject missingVerb =
        JavaFileObjects.forSourceLines(
            "com.example.MissingVerbClient",
            "package com.example;",
            "import io.kestrel.aot.httpclient.HttpClient;",
            "@HttpClient(baseUrl = \"https://api.example.com\")",
            "public interface MissingVerbClient { String ping(); }");
    assertThat(compileSources(missingVerb)).failed();

    JavaFileObject pathMismatch =
        JavaFileObjects.forSourceLines(
            "com.example.MismatchClient",
            "package com.example;",
            "import io.kestrel.aot.annotations.Get;",
            "import io.kestrel.aot.httpclient.HttpClient;",
            "@HttpClient(baseUrl = \"https://api.example.com\")",
            "public interface MismatchClient { @Get(\"/items/{id}\") String get(); }");
    assertThat(compileSources(pathMismatch)).failed();

    JavaFileObject getWithBody =
        JavaFileObjects.forSourceLines(
            "com.example.GetBodyClient",
            "package com.example;",
            "import io.kestrel.aot.annotations.Body;",
            "import io.kestrel.aot.annotations.Get;",
            "import io.kestrel.aot.httpclient.HttpClient;",
            "@HttpClient(baseUrl = \"https://api.example.com\")",
            "public interface GetBodyClient { @Get(\"/items\") String get(@Body String body); }");
    Compilation getBodyComp = compileSources(getWithBody);
    assertThat(getBodyComp).failed();
    assertThat(getBodyComp).hadErrorContaining("@Body is not supported on @Get @HttpClient");

    JavaFileObject multiBody =
        JavaFileObjects.forSourceLines(
            "com.example.MultiBodyClient",
            "package com.example;",
            "import io.kestrel.aot.annotations.Body;",
            "import io.kestrel.aot.annotations.Post;",
            "import io.kestrel.aot.httpclient.HttpClient;",
            "@HttpClient(baseUrl = \"https://api.example.com\")",
            "public interface MultiBodyClient { @Post(\"/items\") String post(@Body String a, @Body String b); }");
    Compilation multiBodyComp = compileSources(multiBody);
    assertThat(multiBodyComp).failed();
    assertThat(multiBodyComp).hadErrorContaining("at most one @Body");

    JavaFileObject nested =
        JavaFileObjects.forSourceLines(
            "com.example.Outer",
            "package com.example;",
            "import io.kestrel.aot.annotations.Get;",
            "import io.kestrel.aot.httpclient.HttpClient;",
            "public class Outer {",
            "  @HttpClient(baseUrl = \"https://api.example.com\")",
            "  public interface InnerClient { @Get(\"/ping\") String ping(); }",
            "}");
    Compilation nestedComp = compileSources(nested);
    assertThat(nestedComp).succeeded();
    assertThat(nestedComp)
        .generatedSourceFile("com.example.Outer_InnerClient_HttpClientImpl")
        .contentsAsUtf8String()
        .contains("@Generated(\"io.kestrel.aot\")");
  }

  @Test
  void avoidsLocalVariableCollisionWithParamNamedReq() {
    JavaFileObject client =
        JavaFileObjects.forSourceLines(
            "com.example.ReqCollisionClient",
            "package com.example;",
            "import io.kestrel.aot.annotations.Get;",
            "import io.kestrel.aot.annotations.QueryParam;",
            "import io.kestrel.aot.httpclient.HttpClient;",
            "@HttpClient(baseUrl = \"https://api.example.com\")",
            "public interface ReqCollisionClient {",
            "  @Get(\"/search\")",
            "  String search(@QueryParam(\"req\") String req);",
            "}");
    Compilation comp = compileSources(client);
    assertThat(comp).succeeded();
    assertThat(comp)
        .generatedSourceFile("com.example.ReqCollisionClient_HttpClientImpl")
        .contentsAsUtf8String()
        .contains("kestrelReq.queryParam(\"req\", req)");
  }

  @Test
  void autoDetectsJsonAnnotationOnDtoTypesWithoutClientMethodOrInterfaceAnnotation()
      throws Exception {
    JavaFileObject reqDto =
        JavaFileObjects.forSourceLines(
            "com.example.ReserveReq",
            "package com.example;",
            "import io.kestrel.json.Json;",
            "@Json public record ReserveReq(int qty) {}");

    JavaFileObject resDto =
        JavaFileObjects.forSourceLines(
            "com.example.ReserveRes",
            "package com.example;",
            "import io.kestrel.json.Json;",
            "@Json public record ReserveRes(String sku, int available) {}");

    JavaFileObject client =
        JavaFileObjects.forSourceLines(
            "com.example.DtoJsonClient",
            "package com.example;",
            "import java.util.List;",
            "import io.kestrel.aot.annotations.Body;",
            "import io.kestrel.aot.annotations.Get;",
            "import io.kestrel.aot.annotations.Post;",
            "import io.kestrel.aot.httpclient.HttpClient;",
            "@HttpClient(baseUrl = \"https://api.example.com\")",
            "public interface DtoJsonClient {",
            "  @Post(\"/reserve\")",
            "  ReserveRes reserve(@Body ReserveReq request);",
            "  @Get(\"/items\")",
            "  List<ReserveRes> list();",
            "}");

    Compilation comp = compileSources(reqDto, resDto, client);
    assertThat(comp).succeeded();
    String generated =
        comp.generatedSourceFile("com.example.DtoJsonClient_HttpClientImpl")
            .orElseThrow()
            .getCharContent(false)
            .toString();
    assertThat(generated).contains("JsonCodec.of(ReserveReq.class)");
    assertThat(generated).contains("JsonCodec.of(ReserveRes.class)");
    assertThat(generated).contains("JsonTypes.listOf(ReserveRes.class)");
  }

  @Test
  void rejectsUnannotatedDtoWithClearHintAndNoCascadingBeanWiringErrors() {
    JavaFileObject app =
        JavaFileObjects.forSourceLines(
            "com.example.BadApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "@Kestrel public class BadApp {}");

    JavaFileObject plainDto =
        JavaFileObjects.forSourceLines(
            "com.example.PlainDto",
            "package com.example;",
            "public record PlainDto(String name) {}");

    JavaFileObject client =
        JavaFileObjects.forSourceLines(
            "com.example.BadClient",
            "package com.example;",
            "import io.kestrel.aot.annotations.Body;",
            "import io.kestrel.aot.annotations.Post;",
            "import io.kestrel.aot.httpclient.HttpClient;",
            "@HttpClient(baseUrl = \"https://api.example.com\")",
            "public interface BadClient {",
            "  @Post(\"/items\")",
            "  PlainDto create(@Body PlainDto dto);",
            "}");

    JavaFileObject routes =
        JavaFileObjects.forSourceLines(
            "com.example.BadRoutes",
            "package com.example;",
            "import io.kestrel.aot.annotations.Get;",
            "import io.kestrel.aot.annotations.Path;",
            "@Path(\"/bad\")",
            "public class BadRoutes {",
            "  public BadRoutes(BadClient client) {}",
            "  @Get public String ok() { return \"ok\"; }",
            "}");

    Compilation comp = compileSources(app, plainDto, client, routes);
    assertThat(comp).failed();
    assertThat(comp)
        .hadErrorContaining(
            "annotate the DTO, method, or @HttpClient interface with @Json, or use String");
    assertThat(comp.errors())
        .noneMatch(diag -> diag.getMessage(null).contains("Unsupported constructor parameter"));
  }
}
