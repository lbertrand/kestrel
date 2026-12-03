package io.kestrel.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

import io.kestrel.Kestrel;
import io.kestrel.ProblemDetailMapper;
import io.kestrel.TestKestrelFakes;
import io.kestrel.exception.PayloadTooLargeException;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class MultipartTest {

  private @Nullable Kestrel server;

  @AfterEach
  void tearDown() {
    if (server != null) {
      server.stop();
    }
  }

  @Test
  void parsesFieldsMultiplePartsAndFilesWithinBounds() throws Exception {
    String boundary = "kestrelBoundary123";
    String payload =
        "--"
            + boundary
            + "\r\n"
            + "Content-Disposition: form-data; name=\"title\"\r\n"
            + "\r\n"
            + "Hello World\r\n"
            + "--"
            + boundary
            + "\r\n"
            + "Content-Disposition: form-data; name=\"tag\"\r\n"
            + "\r\n"
            + "java\r\n"
            + "--"
            + boundary
            + "\r\n"
            + "Content-Disposition: form-data; name=\"tag\"\r\n"
            + "\r\n"
            + "kestrel\r\n"
            + "--"
            + boundary
            + "\r\n"
            + "Content-Disposition: form-data; name=\"file\"; filename=\"note.txt\"\r\n"
            + "Content-Type: text/plain\r\n"
            + "\r\n"
            + "file-bytes\r\n"
            + "--"
            + boundary
            + "--\r\n";

    try (MultipartForm form =
        MultipartForm.parse(
            "multipart/form-data; boundary=\"" + boundary + "\"",
            new ByteArrayInputStream(payload.getBytes(StandardCharsets.UTF_8)),
            4096,
            10)) {
      assertThat(form.field("title")).contains("Hello World");
      assertThat(form.field("missing")).isEmpty();
      assertThat(form.parts("tag"))
          .extracting(MultipartPart::asString)
          .containsExactly("java", "kestrel");
      assertThat(form.parts()).hasSize(4);

      MultipartPart file = form.part("file").orElseThrow();
      assertThat(file.name()).isEqualTo("file");
      assertThat(file.filename()).isEqualTo("note.txt");
      assertThat(file.contentType()).isEqualTo("text/plain");
      assertThat(file.size()).isEqualTo(10L);
      assertThat(file.bytes()).isEqualTo("file-bytes".getBytes(StandardCharsets.UTF_8));
      assertThat(file.inputStream().readAllBytes())
          .isEqualTo("file-bytes".getBytes(StandardCharsets.UTF_8));
    }

    // Exceeds maxTotalBytes -> PayloadTooLargeException
    assertThatThrownBy(
            () ->
                MultipartForm.parse(
                    "multipart/form-data; boundary=" + boundary,
                    new ByteArrayInputStream(payload.getBytes(StandardCharsets.UTF_8)),
                    32,
                    10))
        .isInstanceOf(PayloadTooLargeException.class)
        .satisfies(ex -> assertThat(((PayloadTooLargeException) ex).maxBytes()).isEqualTo(32L));

    // Exceeds maxParts -> PayloadTooLargeException
    assertThatThrownBy(
            () ->
                MultipartForm.parse(
                    "multipart/form-data; boundary=" + boundary,
                    new ByteArrayInputStream(payload.getBytes(StandardCharsets.UTF_8)),
                    4096,
                    2))
        .isInstanceOf(PayloadTooLargeException.class);

    // Invalid content-type / bounds
    assertThatThrownBy(
            () ->
                MultipartForm.parse(
                    "application/json", new ByteArrayInputStream(new byte[0]), 1024, 5))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                MultipartForm.parse(
                    "multipart/form-data; boundary=abc",
                    new ByteArrayInputStream(new byte[0]),
                    0,
                    5))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                MultipartForm.parse(
                    "multipart/form-data; boundary=abc",
                    new ByteArrayInputStream(new byte[0]),
                    100,
                    0))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void mapsPayloadTooLargeTo413AndHandlesLiveMultipartUpload() throws Exception {
    ProblemDetailMapper mapper = ProblemDetailMapper.defaults();
    var fakeReq = new TestKestrelFakes.FakeRequest();
    var fakeRes = new TestKestrelFakes.FakeResponse();
    assertThat(mapper.handle(new PayloadTooLargeException("Too big", 10), fakeReq, fakeRes))
        .isTrue();
    assertThat(fakeRes.statusCode()).isEqualTo(413);

    server =
        Kestrel.create()
            .port(0)
            .routes(
                r ->
                    r.post(
                        "/upload",
                        (req, res) -> {
                          try (MultipartForm form = req.multipart(512, 4)) {
                            MultipartPart file = form.part("doc").orElseThrow();
                            res.ok(
                                form.field("label").orElse("")
                                    + ":"
                                    + file.filename()
                                    + ":"
                                    + file.asString());
                          }
                        }))
            .start();

    String boundary = "b123";
    String okBody =
        "--"
            + boundary
            + "\r\nContent-Disposition: form-data; name=\"label\"\r\n\r\nhi\r\n--"
            + boundary
            + "\r\nContent-Disposition: form-data; name=\"doc\"; filename=\"a.txt\"\r\n\r\n123\r\n--"
            + boundary
            + "--\r\n";

    HttpClient client = HttpClient.newHttpClient();
    HttpRequest okReq =
        HttpRequest.newBuilder()
            .uri(URI.create("http://localhost:" + server.actualPort() + "/upload"))
            .header(HttpHeaderNames.CONTENT_TYPE, "multipart/form-data; boundary=" + boundary)
            .POST(HttpRequest.BodyPublishers.ofString(okBody))
            .build();
    HttpResponse<String> okResp = client.send(okReq, HttpResponse.BodyHandlers.ofString());
    assertThat(okResp.statusCode()).isEqualTo(200);
    assertThat(okResp.body()).isEqualTo("hi:a.txt:123");

    HttpRequest bigReq =
        HttpRequest.newBuilder()
            .uri(URI.create("http://localhost:" + server.actualPort() + "/upload"))
            .header(HttpHeaderNames.CONTENT_TYPE, "multipart/form-data; boundary=" + boundary)
            .POST(HttpRequest.BodyPublishers.ofString("x".repeat(600)))
            .build();
    HttpResponse<String> bigResp = client.send(bigReq, HttpResponse.BodyHandlers.ofString());
    assertThat(bigResp.statusCode()).isEqualTo(413);
    assertThat(bigResp.body()).contains("Payload Too Large");
  }
}
