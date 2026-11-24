package io.kestrel.helidon;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

import io.kestrel.Kestrel;
import io.kestrel.MimeTypes;
import io.kestrel.Response;
import io.kestrel.http.HttpHeaderNames;
import io.kestrel.media.MediaWriter;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class HelidonKestrelReturnHandlerTest {

  private static final MediaWriter<Item> ITEM_WRITER =
      new MediaWriter<>() {
        @Override
        public String contentType() {
          return MimeTypes.APPLICATION_JSON;
        }

        @Override
        public void write(Item value, OutputStream out) {
          try {
            String json = "{\"name\":\"" + value.name() + "\"}";
            out.write(json.getBytes(StandardCharsets.UTF_8));
          } catch (IOException e) {
            throw new UncheckedIOException(e);
          }
        }
      };

  private Kestrel server;
  private HttpClient client;
  private URI baseUri;

  @BeforeEach
  void setUp() {
    server =
        Kestrel.create()
            .port(0)
            .exception(
                IllegalArgumentException.class,
                (ex, req, res) -> res.badRequest("mapped:" + ex.getMessage()))
            .routes(
                router -> {
                  router.post(
                      "/jobs",
                      req ->
                          Response.status(202)
                              .header("X-Job-ID", "123")
                              .body(new Item("queued"), ITEM_WRITER));
                  router.get("/text", req -> Response.ok("Hello return").header("X-Mode", "plain"));
                  router.get("/empty", req -> Response.noContent());
                  router.get(
                      "/redirect",
                      req ->
                          Response.status(302).header(HttpHeaderNames.LOCATION, "/next").build());
                  router.put("/resp-put", req -> Response.ok("put"));
                  router.delete("/resp-delete", req -> Response.noContent());
                  router.patch("/resp-patch", req -> Response.ok("patch"));
                  router.get("/missing-writer", req -> Response.ok(new Item("oops")));
                  router.get(
                      "/fail-response",
                      req -> {
                        throw new IllegalArgumentException("bad-response");
                      });

                  router.get(
                      "/items/{id}",
                      ITEM_WRITER,
                      req -> {
                        String id = req.pathParam("id").orElseThrow();
                        if ("none".equals(id)) {
                          return null;
                        }
                        if ("boom".equals(id)) {
                          throw new IllegalArgumentException("bad-result");
                        }
                        return new Item("get-" + id);
                      });
                  router.post("/items", ITEM_WRITER, req -> new Item("created"));
                  router.put("/items", ITEM_WRITER, req -> new Item("updated"));
                  router.delete("/items", ITEM_WRITER, req -> new Item("deleted"));
                  router.patch("/items", ITEM_WRITER, req -> new Item("patched"));
                })
            .start();

    client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    baseUri = URI.create("http://localhost:" + server.actualPort());
  }

  @AfterEach
  void tearDown() {
    if (server != null) {
      server.stop();
    }
  }

  @Test
  void responseHandlerSupportsStatusHeadersAndMediaWriter() throws Exception {
    HttpResponse<String> response = send("POST", "/jobs");

    assertThat(response.statusCode()).isEqualTo(202);
    assertThat(response.headers().firstValue("X-Job-ID")).hasValue("123");
    assertThat(response.headers().firstValue(HttpHeaderNames.CONTENT_TYPE))
        .hasValue(MimeTypes.APPLICATION_JSON);
    assertThat(response.body()).isEqualTo("{\"name\":\"queued\"}");
  }

  @Test
  void responseHandlerSupportsPlainTextNoContentAndEmptyRedirect() throws Exception {
    HttpResponse<String> text = send("GET", "/text");
    assertThat(text.statusCode()).isEqualTo(200);
    assertThat(text.headers().firstValue("X-Mode")).hasValue("plain");
    assertThat(text.body()).isEqualTo("Hello return");

    HttpResponse<String> empty = send("GET", "/empty");
    assertThat(empty.statusCode()).isEqualTo(204);
    assertThat(empty.body()).isEmpty();

    HttpResponse<String> redirect = send("GET", "/redirect");
    assertThat(redirect.statusCode()).isEqualTo(302);
    assertThat(redirect.headers().firstValue(HttpHeaderNames.LOCATION)).hasValue("/next");
    assertThat(redirect.body()).isEmpty();

    HttpResponse<String> put = send("PUT", "/resp-put");
    assertThat(put.statusCode()).isEqualTo(200);
    assertThat(put.body()).isEqualTo("put");

    HttpResponse<String> delete = send("DELETE", "/resp-delete");
    assertThat(delete.statusCode()).isEqualTo(204);
    assertThat(delete.body()).isEmpty();

    HttpResponse<String> patch = send("PATCH", "/resp-patch");
    assertThat(patch.statusCode()).isEqualTo(200);
    assertThat(patch.body()).isEqualTo("patch");
  }

  @Test
  void responseHandlerWithoutWriterForPojoReturnsServerError() throws Exception {
    HttpResponse<String> response = send("GET", "/missing-writer");

    assertThat(response.statusCode()).isEqualTo(500);
  }

  @Test
  void resultHandlerSupportsAllVerbsNullAs404AndGlobalExceptions() throws Exception {
    assertJson("GET", "/items/42", 200, "{\"name\":\"get-42\"}");
    assertThat(send("GET", "/items/none").statusCode()).isEqualTo(404);
    assertJson("POST", "/items", 201, "{\"name\":\"created\"}");
    assertJson("PUT", "/items", 200, "{\"name\":\"updated\"}");
    assertJson("DELETE", "/items", 200, "{\"name\":\"deleted\"}");
    assertJson("PATCH", "/items", 200, "{\"name\":\"patched\"}");

    HttpResponse<String> errResult = send("GET", "/items/boom");
    assertThat(errResult.statusCode()).isEqualTo(400);
    assertThat(errResult.body()).isEqualTo("mapped:bad-result");

    HttpResponse<String> errResponse = send("GET", "/fail-response");
    assertThat(errResponse.statusCode()).isEqualTo(400);
    assertThat(errResponse.body()).isEqualTo("mapped:bad-response");
  }

  private void assertJson(String method, String path, int status, String body) throws Exception {
    HttpResponse<String> response = send(method, path);
    assertThat(response.statusCode()).isEqualTo(status);
    assertThat(response.headers().firstValue(HttpHeaderNames.CONTENT_TYPE))
        .hasValue(MimeTypes.APPLICATION_JSON);
    assertThat(response.body()).isEqualTo(body);
  }

  private HttpResponse<String> send(String method, String path) throws Exception {
    HttpRequest request =
        HttpRequest.newBuilder(baseUri.resolve(path))
            .method(method, HttpRequest.BodyPublishers.noBody())
            .build();
    return client.send(request, HttpResponse.BodyHandlers.ofString());
  }

  private record Item(String name) {}
}
