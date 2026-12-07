package io.kestrel.aot.features.openapi;

import static com.google.testing.compile.CompilationSubject.assertThat;

import javax.tools.JavaFileObject;
import javax.tools.StandardLocation;

import io.kestrel.aot.core.KestrelAotProcessor;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.Compiler;
import com.google.testing.compile.JavaFileObjects;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;

class OpenApiAotExtensionTest {

  @Test
  void generatesOpenApiJsonYamlAndApplicationWiring() throws Exception {
    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.PetApp",
            """
            package com.example;

            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.aot.openapi.OpenApi;
            import io.kestrel.aot.openapi.OpenApiUiMode;

            @Kestrel
            @OpenApi(
                title = "Pet Store API",
                version = "2.1.0",
                description = "Manage pets",
                servers = {"https://api.pets.example.com"},
                jsonPath = "/api/openapi.json",
                yamlPath = "/api/openapi.yaml",
                ui = OpenApiUiMode.SWAGGER_UI,
                uiPath = "/api/docs")
            public class PetApp {}
            """);

    JavaFileObject model =
        JavaFileObjects.forSourceString(
            "com.example.Pet",
            """
            package com.example;

            import io.kestrel.aot.openapi.Schema;
            import io.kestrel.aot.validation.Min;
            import io.kestrel.aot.validation.NotBlank;
            import io.kestrel.json.Json;
            import java.time.Instant;
            import java.util.List;
            import java.util.UUID;
            import org.jspecify.annotations.Nullable;

            @Json
            public record Pet(
                UUID id,
                @NotBlank @Schema(description = "Pet name", example = "Rex") String name,
                @Min(0) int age,
                List<String> tags,
                @Nullable String nickname,
                Instant createdAt,
                @Schema(hidden = true) String internalSecret) {}
            """);

    JavaFileObject controller =
        JavaFileObjects.forSourceString(
            "com.example.PetRoutes",
            """
            package com.example;

            import io.kestrel.KestrelRequest;
            import io.kestrel.Response;
            import io.kestrel.aot.annotations.Body;
            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.HeaderParam;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.PathParam;
            import io.kestrel.aot.annotations.Post;
            import io.kestrel.aot.annotations.QueryParam;
            import io.kestrel.aot.annotations.Text;
            import io.kestrel.aot.openapi.ApiResponse;
            import io.kestrel.aot.openapi.Operation;
            import io.kestrel.aot.openapi.Tag;
            import io.kestrel.aot.security.RolesAllowed;
            import io.kestrel.aot.validation.Valid;
            import io.kestrel.json.Json;
            import java.util.Optional;
            import java.util.UUID;

            @Path("/pets")
            @Tag("Pets")
            public class PetRoutes {

              @Get("/{id}")
              @Json
              @Operation(summary = "Get a pet", operationId = "findPet")
              @ApiResponse(status = 404, description = "Pet not found")
              public Pet getPet(
                  @PathParam("id") UUID id,
                  @QueryParam("verbose") Optional<Boolean> verbose,
                  @HeaderParam("X-Client") Optional<String> clientHeader,
                  KestrelRequest req) {
                return null;
              }

              @Post("/")
              @Json
              @RolesAllowed({"ADMIN"})
              @ApiResponse(status = 201, description = "Pet created")
              public Response<Pet> createPet(@Valid @Body @Json Pet pet) {
                return Response.created(pet);
              }

              @Get("/secret")
              @Text
              @Operation(hidden = true)
              public String hiddenEndpoint() {
                return "secret";
              }
            }
            """);

    JavaFileObject client =
        JavaFileObjects.forSourceString(
            "com.example.ExternalPetClient",
            """
            package com.example;

            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.httpclient.HttpClient;

            @HttpClient(baseUrl = "https://external.example.com")
            public interface ExternalPetClient {
              @Get("/external")
              String fetch();
            }
            """);

    Compilation compilation =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(app, model, controller, client);
    assertThat(compilation).succeeded();

    assertThat(compilation)
        .generatedSourceFile("com.example.PetApp_AotApplication")
        .contentsAsUtf8String()
        .contains(
            "builder.routes(OpenApi.fromClasspath(\"META-INF/kestrel/openapi.json\","
                + " \"META-INF/kestrel/openapi.yaml\", \"Pet Store API\")"
                + ".jsonPath(\"/api/openapi.json\")"
                + ".yamlPath(\"/api/openapi.yaml\")"
                + ".ui(OpenApiUi.SWAGGER_UI)"
                + ".uiPath(\"/api/docs\"))");

    String json =
        compilation
            .generatedFile(StandardLocation.CLASS_OUTPUT, "", OpenApiAotExtension.JSON_RESOURCE)
            .orElseThrow()
            .getCharContent(false)
            .toString();
    Assertions.assertThat(json)
        .contains("\"openapi\": \"3.1.0\"")
        .contains("\"title\": \"Pet Store API\"")
        .contains("\"operationId\": \"findPet\"")
        .contains("\"/pets/{id}\"")
        .contains("\"400\"")
        .contains("\"401\"")
        .contains("\"403\"")
        .contains("\"404\"")
        .contains("\"bearerAuth\"")
        .doesNotContain("internalSecret")
        .doesNotContain("/pets/secret")
        .doesNotContain("/external");

    String yaml =
        compilation
            .generatedFile(StandardLocation.CLASS_OUTPUT, "", OpenApiAotExtension.YAML_RESOURCE)
            .orElseThrow()
            .getCharContent(false)
            .toString();
    Assertions.assertThat(yaml).contains("openapi: \"3.1.0\"").contains("title: Pet Store API");
  }

  @Test
  void extractsRichSchemasVerbsConstraintsEnumsRecursionAndNameCollisions() throws Exception {
    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.RichApp",
            """
            package com.example;

            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.aot.openapi.OpenApi;
            import io.kestrel.aot.openapi.OpenApiUiMode;

            @Kestrel
            @OpenApi(title = "Rich API", ui = OpenApiUiMode.SCALAR)
            public class RichApp {}
            """);

    JavaFileObject statusEnum =
        JavaFileObjects.forSourceString(
            "com.example.Status",
            """
            package com.example;

            public enum Status {
              ACTIVE,
              PAUSED
            }
            """);

    JavaFileObject pojo =
        JavaFileObjects.forSourceString(
            "com.example.PojoInfo",
            """
            package com.example;

            import io.kestrel.aot.openapi.Schema;
            import io.kestrel.json.Json;

            @Json
            @Schema(description = "POJO wrapper")
            public final class PojoInfo {
              private final String label;
              @Schema(hidden = true)
              private final String secret = "";

              public PojoInfo(String label) {
                this.label = label;
              }

              public String getLabel() {
                return label;
              }
            }
            """);

    JavaFileObject altItem =
        JavaFileObjects.forSourceString(
            "com.example.other.Item",
            """
            package com.example.other;

            import io.kestrel.json.Json;

            @Json
            public record Item(String code) {}
            """);

    JavaFileObject mainItem =
        JavaFileObjects.forSourceString(
            "com.example.Item",
            """
            package com.example;

            import io.kestrel.aot.openapi.Schema;
            import io.kestrel.aot.validation.Email;
            import io.kestrel.aot.validation.Max;
            import io.kestrel.aot.validation.NotEmpty;
            import io.kestrel.aot.validation.Pattern;
            import io.kestrel.aot.validation.Positive;
            import io.kestrel.aot.validation.PositiveOrZero;
            import io.kestrel.aot.validation.Size;
            import io.kestrel.json.Json;
            import java.math.BigDecimal;
            import java.math.BigInteger;
            import java.net.URI;
            import java.time.Duration;
            import java.time.LocalDate;
            import java.time.LocalTime;
            import java.util.List;
            import java.util.Map;

            @Json
            public record Item(
                @NotEmpty @Size(min = 2, max = 40) @Pattern(regexp = "^[a-z]+$") String slug,
                @Email @Schema(format = "idn-email") String contact,
                @Positive float weight,
                @PositiveOrZero @Max(100) short score,
                double ratio,
                byte flag,
                char code,
                long count,
                boolean enabled,
                BigInteger seq,
                LocalDate date,
                LocalTime time,
                Duration ttl,
                URI link,
                Status status,
                String[] aliases,
                @NotEmpty @Size(min = 1, max = 5) List<Item> children,
                Map<String, BigDecimal> metrics,
                PojoInfo pojo,
                com.example.other.Item otherItem) {}
            """);

    JavaFileObject routes =
        JavaFileObjects.forSourceString(
            "com.example.RichRoutes",
            """
            package com.example;

            import io.kestrel.aot.annotations.Body;
            import io.kestrel.aot.annotations.CookieParam;
            import io.kestrel.aot.annotations.Delete;
            import io.kestrel.aot.annotations.Patch;
            import io.kestrel.aot.annotations.PathParam;
            import io.kestrel.aot.annotations.Put;
            import io.kestrel.aot.annotations.Text;
            import io.kestrel.aot.openapi.Operation;
            import io.kestrel.aot.openapi.Schema;
            import io.kestrel.aot.openapi.Tag;
            import io.kestrel.aot.security.Authenticated;
            import io.kestrel.aot.validation.Valid;
            import io.kestrel.json.Json;
            import java.util.Optional;

            @Authenticated
            public class RichRoutes {

              @Put("/items/{id}")
              @Json
              @Tag("Items")
              @Operation(
                  tags = {"Catalog"},
                  description = "Updates an item")
              @Deprecated
              public Item update(
                  @PathParam("id") @Schema(description = "Item identifier") String id,
                  @CookieParam("session") Optional<String> session,
                  @Valid @Body @Json @Schema(description = "Payload") Item item) {
                return item;
              }

              @Patch("/items/{id}/note")
              @Text
              public String patchNote(@PathParam("id") String id, @Body String note) {
                return note;
              }

              @Delete("/items/{id}")
              public void delete(@PathParam("id") String id) {}

              @Patch("/items/{id}/smart")
              public String smartText(
                  @PathParam("id") String id,
                  @io.kestrel.aot.annotations.Value("app.env") String env) {
                return env;
              }
            }
            """);

    Compilation compilation =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(app, statusEnum, pojo, altItem, mainItem, routes);
    assertThat(compilation).succeeded();

    String json =
        compilation
            .generatedFile(StandardLocation.CLASS_OUTPUT, "", OpenApiAotExtension.JSON_RESOURCE)
            .orElseThrow()
            .getCharContent(false)
            .toString();
    Assertions.assertThat(json)
        .contains("\"Item2\"")
        .contains("\"Status\"")
        .contains("\"PojoInfo\"")
        .contains("\"deprecated\": true")
        .contains("\"204\"")
        .contains("\"in\": \"cookie\"")
        .contains("\"text/plain\"");
  }

  @Test
  void handlesNoOpenApiAndRequiredParamsAndBlankDescriptions() throws Exception {
    Compilation noOpenApiComp =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(
                JavaFileObjects.forSourceString(
                    "com.example.PlainApp",
                    """
                    package com.example;
                    import io.kestrel.aot.annotations.Kestrel;
                    import io.kestrel.aot.annotations.Get;
                    import io.kestrel.aot.annotations.Path;

                    @Kestrel
                    public class PlainApp {}
                    """),
                JavaFileObjects.forSourceString(
                    "com.example.PlainRoutes",
                    """
                    package com.example;
                    import io.kestrel.aot.annotations.Get;
                    import io.kestrel.aot.annotations.Path;

                    @Path("/plain")
                    public class PlainRoutes {
                      @Get("/")
                      public String ok() { return "ok"; }
                    }
                    """));
    assertThat(noOpenApiComp).succeeded();

    Compilation customUiComp =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(
                JavaFileObjects.forSourceString(
                    "com.example.ScalarApp",
                    """
                    package com.example;
                    import io.kestrel.aot.annotations.Kestrel;
                    import io.kestrel.aot.openapi.OpenApi;
                    import io.kestrel.aot.openapi.OpenApiUiMode;

                    @Kestrel
                    @OpenApi(title = "Scalar API", ui = OpenApiUiMode.SCALAR, uiPath = "/scalar")
                    public class ScalarApp {}
                    """),
                JavaFileObjects.forSourceString(
                    "com.example.ScalarRoutes",
                    """
                    package com.example;
                    import io.kestrel.ConfigRef;
                    import io.kestrel.KestrelResponse;
                    import io.kestrel.Response;
                    import io.kestrel.aot.annotations.Body;
                    import io.kestrel.aot.annotations.ConfigPrefix;
                    import io.kestrel.aot.annotations.CookieParam;
                    import io.kestrel.aot.annotations.Delete;
                    import io.kestrel.aot.annotations.Get;
                    import io.kestrel.aot.annotations.HeaderParam;
                    import io.kestrel.aot.annotations.Post;
                    import io.kestrel.aot.annotations.QueryParam;
                    import io.kestrel.aot.annotations.Text;
                    import io.kestrel.aot.openapi.ApiResponse;
                    import io.kestrel.aot.openapi.Operation;
                    import io.kestrel.aot.openapi.Schema;
                    import io.kestrel.aot.openapi.Tag;
                    import io.kestrel.aot.security.RequiresPermission;
                    import io.kestrel.aot.validation.Min;
                    import io.kestrel.aot.validation.Size;
                    import io.kestrel.aot.validation.Valid;
                    import io.kestrel.json.Json;
                    import java.net.URL;
                    import java.util.Optional;
                    import java.util.Set;
                    import org.jspecify.annotations.Nullable;

                    public class ScalarRoutes {
                      @ConfigPrefix("app")
                      public record AppCfg(String name) {}

                      @Json
                      public record SmallDto(
                          @Size(max = 10) String code,
                          @Size(min = 1) Set<String> labels,
                          @Min(1) @Nullable Integer rank,
                          @Schema() @Size() CharSequence text,
                          Float boxedFloat,
                          Double boxedDouble,
                          Boolean boxedBool,
                          Long boxedLong,
                          Byte boxedByte,
                          Short boxedShort,
                          java.math.BigDecimal amount,
                          java.time.OffsetDateTime offsetAt,
                          java.time.ZonedDateTime zonedAt) {}

                      public String helper() { return "ignored"; }

                      @Get("/req")
                      @ApiResponse(status = 200)
                      @ApiResponse(status = 409)
                      public Set<URL> query(
                          @QueryParam("q") @Schema(example = "abc", format = "slug") String q,
                          @HeaderParam("X-H") String h,
                          @CookieParam("c") String c,
                          ConfigRef<AppCfg> cfg,
                          KestrelResponse res) {
                        return Set.of();
                      }

                      @Post("/explicit-errors")
                      @Json
                      @RequiresPermission({"orders:write"})
                      @Operation(tags = {" "})
                      @ApiResponse(status = 400, description = "Invalid DTO")
                      @ApiResponse(status = 401, description = "Unauth")
                      @ApiResponse(status = 403, description = "Denied")
                      public Response<SmallDto> createWithExplicitErrors(
                          @Valid @Body @Json SmallDto dto) {
                        return Response.ok(dto);
                      }

                      @Post("/plain-body")
                      @Text
                      public String plainBody(@Body @Text String raw) {
                        return raw;
                      }

                      @Delete("/void-custom/")
                      @Tag(" ")
                      @Operation(summary = "", description = "")
                      @ApiResponse(status = 200)
                      public void deleteCustom(@QueryParam("opt") Optional<Double> opt) {}

                      @Post("/created-blank")
                      @Json
                      @ApiResponse(status = 201)
                      public Response<SmallDto> createdBlank(@Valid @Body @Json SmallDto dto) {
                        return Response.created(dto);
                      }
                    }
                    """));
    assertThat(customUiComp).succeeded();
    assertThat(customUiComp)
        .generatedSourceFile("com.example.ScalarApp_AotApplication")
        .contentsAsUtf8String()
        .contains(".ui(OpenApiUi.SCALAR).uiPath(\"/scalar\")");
  }

  @Test
  void rejectsInvalidOpenApiAnnotationsAtCompileTime() {
    Compilation duplicateComp =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(
                JavaFileObjects.forSourceString(
                    "com.example.AppOne",
                    """
                    package com.example;
                    import io.kestrel.aot.annotations.Kestrel;
                    import io.kestrel.aot.openapi.OpenApi;
                    @Kestrel @OpenApi(title = "One") public class AppOne {}
                    """),
                JavaFileObjects.forSourceString(
                    "com.example.AppTwo",
                    """
                    package com.example;
                    import io.kestrel.aot.annotations.Kestrel;
                    import io.kestrel.aot.openapi.OpenApi;
                    @Kestrel @OpenApi(title = "Two") public class AppTwo {}
                    """));
    assertThat(duplicateComp).failed();
    assertThat(duplicateComp).hadErrorContaining("Duplicate @OpenApi declaration");

    assertFails(
        """
        package com.example;
        import io.kestrel.aot.openapi.OpenApi;

        @OpenApi(title = "Bad")
        public class TestUnit {}
        """,
        "@OpenApi must be declared on a class annotated with @Kestrel");

    assertFails(
        """
        package com.example;
        import io.kestrel.aot.annotations.Kestrel;
        import io.kestrel.aot.openapi.OpenApi;

        @Kestrel
        @OpenApi(title = " ")
        public class TestUnit {}
        """,
        "@OpenApi title must not be blank");

    assertFails(
        """
        package com.example;
        import io.kestrel.aot.annotations.Kestrel;
        import io.kestrel.aot.openapi.OpenApi;

        @Kestrel
        @OpenApi(title = "API", version = " ")
        public class TestUnit {}
        """,
        "@OpenApi version must not be blank");

    assertFails(
        """
        package com.example;
        import io.kestrel.aot.annotations.Kestrel;
        import io.kestrel.aot.openapi.OpenApi;

        @Kestrel
        @OpenApi(title = "API", servers = {" "})
        public class TestUnit {}
        """,
        "@OpenApi servers must not contain blank entries");

    assertFails(
        """
        package com.example;
        import io.kestrel.aot.annotations.Kestrel;
        import io.kestrel.aot.openapi.OpenApi;

        @Kestrel
        @OpenApi(title = "API", jsonPath = "no-slash")
        public class TestUnit {}
        """,
        "@OpenApi jsonPath must start with '/'");

    assertFails(
        """
        package com.example;
        import io.kestrel.aot.annotations.Kestrel;
        import io.kestrel.aot.openapi.OpenApi;

        @Kestrel
        @OpenApi(title = "API", yamlPath = "no-slash")
        public class TestUnit {}
        """,
        "@OpenApi yamlPath must start with '/'");

    assertFails(
        """
        package com.example;
        import io.kestrel.aot.annotations.Kestrel;
        import io.kestrel.aot.openapi.OpenApi;

        @Kestrel
        @OpenApi(title = "API", uiPath = "no-slash")
        public class TestUnit {}
        """,
        "@OpenApi uiPath must start with '/'");

    assertFails(
        """
        package com.example;
        import io.kestrel.aot.annotations.Kestrel;
        import io.kestrel.aot.openapi.OpenApi;

        @Kestrel
        @OpenApi(title = "API", jsonPath = "/spec", yamlPath = "/spec")
        public class TestUnit {}
        """,
        "@OpenApi jsonPath and yamlPath must be distinct");

    assertFails(
        """
        package com.example;
        import io.kestrel.aot.annotations.Kestrel;
        import io.kestrel.aot.openapi.OpenApi;
        import io.kestrel.aot.openapi.OpenApiUiMode;

        @Kestrel
        @OpenApi(title = "API", ui = OpenApiUiMode.SCALAR, uiPath = "/openapi.yaml")
        public class TestUnit {}
        """,
        "@OpenApi uiPath must be distinct");
  }

  @Test
  void supportsTypeUseNullableResponseVoidAndPost201Default() throws Exception {
    Compilation comp =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(
                JavaFileObjects.forSourceString(
                    "com.example.RestApp",
                    """
                    package com.example;
                    import io.kestrel.Response;
                    import io.kestrel.aot.annotations.Get;
                    import io.kestrel.aot.annotations.Kestrel;
                    import io.kestrel.aot.annotations.Path;
                    import io.kestrel.aot.annotations.Post;
                    import io.kestrel.aot.annotations.Text;
                    import io.kestrel.aot.openapi.OpenApi;
                    import io.kestrel.json.Json;
                    import org.jspecify.annotations.Nullable;

                    @Kestrel
                    @OpenApi(title = "Rest")
                    @Path("/items")
                    public class RestApp {
                      @Json
                      public record Item(String id, @Nullable String note) {}

                      @Post
                      @Json
                      public Item create() {
                        return new Item("1", null);
                      }

                      @Get("/maybe")
                      @Text
                      public @Nullable String maybe() {
                        return null;
                      }

                      @Get("/void")
                      public Response<Void> empty() {
                        return Response.noContent();
                      }
                    }
                    """));
    assertThat(comp).succeeded();
    String json =
        comp.generatedFile(
                javax.tools.StandardLocation.CLASS_OUTPUT, "", "META-INF/kestrel/openapi.json")
            .orElseThrow()
            .getCharContent(false)
            .toString();
    org.assertj.core.api.Assertions.assertThat(json)
        .contains("\"201\"")
        .contains("\"Created\"")
        .contains("\"204\"")
        .contains("\"null\"");
  }

  private static void assertFails(String source, String expectedError) {
    Compilation compilation =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(JavaFileObjects.forSourceString("com.example.TestUnit", source));
    assertThat(compilation).failed();
    assertThat(compilation).hadErrorContaining(expectedError);
  }
}
