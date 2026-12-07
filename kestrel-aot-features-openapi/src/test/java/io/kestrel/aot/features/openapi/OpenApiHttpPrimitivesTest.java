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

class OpenApiHttpPrimitivesTest {

  @Test
  void generatesOpenApiForPaginationSseAndMultipartRoutes() throws Exception {
    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.MediaApp",
            """
            package com.example;

            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.aot.openapi.OpenApi;

            @Kestrel
            @OpenApi(title = "Media API", version = "1.0.0")
            public class MediaApp {}
            """);

    JavaFileObject itemDto =
        JavaFileObjects.forSourceString(
            "com.example.ItemDto",
            """
            package com.example;

            import io.kestrel.json.Json;

            @Json
            public record ItemDto(String id, String name) {}
            """);

    JavaFileObject controller =
        JavaFileObjects.forSourceString(
            "com.example.MediaRoutes",
            """
            package com.example;

            import io.kestrel.CursorPage;
            import io.kestrel.Page;
            import io.kestrel.PageRequest;
            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Multipart;
            import io.kestrel.aot.annotations.Pagination;
            import io.kestrel.aot.annotations.Part;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Post;
            import io.kestrel.aot.annotations.Sse;
            import io.kestrel.aot.annotations.Text;
            import io.kestrel.http.MultipartForm;
            import io.kestrel.http.MultipartPart;
            import io.kestrel.http.SseEmitter;
            import io.kestrel.json.Json;
            import java.util.List;
            import java.util.Optional;

            @Path("/api")
            public class MediaRoutes {

              @Get("/items")
              @Json
              @io.kestrel.aot.annotations.CacheControl(etag = true, maxAge = "PT5M")
              public Page<ItemDto> list(@Pagination(defaultLimit = 10, maxLimit = 50) PageRequest page) {
                return Page.of(List.of(), 0L, page);
              }

              @Get("/cursor")
              @Json
              public CursorPage<ItemDto> cursor() {
                return CursorPage.of(List.of(), null);
              }

              @Get("/events")
              @Sse
              public void events(SseEmitter emitter) {}

              @Post("/upload")
              @Multipart
              @Json
              public ItemDto upload(
                  @Part("file") MultipartPart file,
                  @Part("description") Optional<String> description) {
                return new ItemDto("1", file.filename() != null ? file.filename() : "unnamed");
              }

              @Post("/upload-multi")
              @Multipart
              @Json
              public ItemDto uploadMulti(
                  @Part("files") List<MultipartPart> files,
                  @Part("note") Optional<String> note) {
                return new ItemDto("2", note.orElse("none"));
              }

              @Post("/upload-raw")
              @Multipart
              @Text
              public String uploadRaw(MultipartForm form) {
                return "ok";
              }
            }
            """);

    Compilation compilation =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(app, itemDto, controller);

    assertThat(compilation).succeeded();

    JavaFileObject jsonResource =
        compilation
            .generatedFile(StandardLocation.CLASS_OUTPUT, "", "META-INF/kestrel/openapi.json")
            .orElseThrow();
    String json = jsonResource.getCharContent(false).toString();

    Assertions.assertThat(json)
        .contains("\"/api/items\"")
        .contains("\"name\": \"offset\"")
        .contains("\"name\": \"limit\"")
        .contains("\"name\": \"If-None-Match\"")
        .contains("\"304\"")
        .contains("\"maximum\": 50")
        .contains("\"/api/cursor\"")
        .contains("\"nextCursor\"")
        .contains("\"hasMore\"")
        .contains("\"#/components/schemas/ItemDto\"")
        .contains("\"/api/events\"")
        .contains("\"text/event-stream\"")
        .contains("\"/api/upload\"")
        .contains("\"multipart/form-data\"")
        .contains("\"format\": \"binary\"")
        .contains("\"413\"")
        .contains("\"Payload Too Large\"")
        .doesNotContain("PageRequest")
        .doesNotContain("SseEmitter")
        .doesNotContain("MultipartPart");
  }
}
