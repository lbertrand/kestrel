package io.kestrel.helidon;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

import io.kestrel.Kestrel;
import io.kestrel.MimeTypes;
import io.kestrel.http.HttpHeaderNames;
import io.kestrel.media.MediaCodec;
import io.kestrel.media.MediaWriter;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HelidonKestrelMediaCodecTest {

  private static final MediaCodec<Item> ITEM_CODEC = new ItemCodec();

  private Kestrel server;
  private HttpClient client;
  private URI baseUri;

  @BeforeEach
  void setUp() {
    server =
        Kestrel.create()
            .port(0)
            .routes(
                router -> {
                  router.post(
                      "/items",
                      (req, res) -> {
                        Item input = req.body(ITEM_CODEC);
                        res.created(input, ITEM_CODEC, "/items/1");
                      });
                  router.get(
                      "/items/close",
                      (req, res) -> res.ok(new Item("closed"), new ClosingItemWriter()));
                  router.get(
                      "/items/accepted",
                      (req, res) -> res.status(202).send(new Item("queued"), ITEM_CODEC));
                  router.get(
                      "/items/bad", (req, res) -> res.badRequest(new Item("invalid"), ITEM_CODEC));
                  router.get(
                      "/items/missing",
                      (req, res) -> res.notFound(new Item("missing"), ITEM_CODEC));
                })
            .start();
    client = HttpClient.newHttpClient();
    baseUri = URI.create("http://localhost:" + server.actualPort());
  }

  @AfterEach
  void tearDown() {
    if (server != null) {
      server.stop();
    }
  }

  @Test
  void shouldReadBodyAndRespondCreatedWithLocationAndContentType() throws Exception {
    HttpRequest request =
        HttpRequest.newBuilder(baseUri.resolve("/items"))
            .header(HttpHeaderNames.CONTENT_TYPE, MimeTypes.APPLICATION_JSON)
            .POST(HttpRequest.BodyPublishers.ofString("{\"name\":\"kestrel\"}"))
            .build();

    HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

    assertThat(response.statusCode()).isEqualTo(201);
    assertThat(response.headers().firstValue(HttpHeaderNames.LOCATION)).hasValue("/items/1");
    assertThat(response.headers().firstValue(HttpHeaderNames.CONTENT_TYPE))
        .hasValue(MimeTypes.APPLICATION_JSON);
    assertThat(response.body()).isEqualTo("{\"name\":\"kestrel\"}");
  }

  @Test
  void shouldHandleWriterThatClosesOutputStream() throws Exception {
    HttpResponse<String> response = get("/items/close");

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.headers().firstValue(HttpHeaderNames.CONTENT_TYPE))
        .hasValue(MimeTypes.APPLICATION_JSON);
    assertThat(response.body()).isEqualTo("{\"name\":\"closed\"}");
  }

  @Test
  void shouldPreserveExplicitStatusOnSend() throws Exception {
    HttpResponse<String> response = get("/items/accepted");

    assertThat(response.statusCode()).isEqualTo(202);
    assertThat(response.headers().firstValue(HttpHeaderNames.CONTENT_TYPE))
        .hasValue(MimeTypes.APPLICATION_JSON);
    assertThat(response.body()).isEqualTo("{\"name\":\"queued\"}");
  }

  @Test
  void shouldSendBadRequestAndNotFoundWithMediaWriter() throws Exception {
    HttpResponse<String> badResponse = get("/items/bad");
    assertThat(badResponse.statusCode()).isEqualTo(400);
    assertThat(badResponse.headers().firstValue(HttpHeaderNames.CONTENT_TYPE))
        .hasValue(MimeTypes.APPLICATION_JSON);
    assertThat(badResponse.body()).isEqualTo("{\"name\":\"invalid\"}");

    HttpResponse<String> missingResponse = get("/items/missing");
    assertThat(missingResponse.statusCode()).isEqualTo(404);
    assertThat(missingResponse.headers().firstValue(HttpHeaderNames.CONTENT_TYPE))
        .hasValue(MimeTypes.APPLICATION_JSON);
    assertThat(missingResponse.body()).isEqualTo("{\"name\":\"missing\"}");
  }

  private HttpResponse<String> get(String path) throws IOException, InterruptedException {
    HttpRequest request = HttpRequest.newBuilder(baseUri.resolve(path)).GET().build();
    return client.send(request, HttpResponse.BodyHandlers.ofString());
  }

  private record Item(String name) {}

  private static final class ItemCodec implements MediaCodec<Item> {

    @Override
    public String contentType() {
      return MimeTypes.APPLICATION_JSON;
    }

    @Override
    public Item read(InputStream in) {
      try {
        String raw = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        String extracted = raw.replace("{\"name\":\"", "").replace("\"}", "");
        return new Item(extracted);
      } catch (IOException e) {
        throw new IllegalStateException(e);
      }
    }

    @Override
    public void write(Item value, OutputStream out) {
      try {
        String json = "{\"name\":\"" + value.name() + "\"}";
        out.write(json.getBytes(StandardCharsets.UTF_8));
      } catch (IOException e) {
        throw new IllegalStateException(e);
      }
    }
  }

  private static final class ClosingItemWriter implements MediaWriter<Item> {

    @Override
    public String contentType() {
      return MimeTypes.APPLICATION_JSON;
    }

    @Override
    public void write(Item value, OutputStream out) {
      try {
        String json = "{\"name\":\"" + value.name() + "\"}";
        out.write(json.getBytes(StandardCharsets.UTF_8));
        out.close();
      } catch (IOException e) {
        throw new IllegalStateException(e);
      }
    }
  }
}
