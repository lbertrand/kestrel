package io.kestrel.helidon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import io.kestrel.TestKestrelFakes.TrackableOutputStream;
import io.kestrel.exception.MediaMappingException;
import io.kestrel.http.HttpHeaderNames;
import io.kestrel.media.MediaWriter;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class HelidonKestrelResponseTest {

  private FakeServerResponse helidonResponse;
  private HelidonKestrelResponse kestrelResponse;

  @BeforeEach
  void setUp() {
    helidonResponse = new FakeServerResponse();
    kestrelResponse = new HelidonKestrelResponse(helidonResponse);
  }

  @Test
  void testStatus() {
    assertThat(kestrelResponse.statusCode()).isEqualTo(200);
    kestrelResponse.status(202);
    assertThat(kestrelResponse.statusCode()).isEqualTo(202);
    assertThat(helidonResponse.statusCode()).isEqualTo(202);
  }

  @Test
  void testStatusCodeTracksConvenienceMethods() {
    kestrelResponse.created("/loc");
    assertThat(kestrelResponse.statusCode()).isEqualTo(201);

    kestrelResponse.noContent();
    assertThat(kestrelResponse.statusCode()).isEqualTo(204);

    kestrelResponse.notFound();
    assertThat(kestrelResponse.statusCode()).isEqualTo(404);

    kestrelResponse.status(200);
    kestrelResponse.notFound("none");
    assertThat(kestrelResponse.statusCode()).isEqualTo(404);

    kestrelResponse.badRequest("bad");
    assertThat(kestrelResponse.statusCode()).isEqualTo(400);

    kestrelResponse.ok();
    assertThat(kestrelResponse.statusCode()).isEqualTo(200);

    kestrelResponse.status(418);
    kestrelResponse.ok("tea");
    assertThat(kestrelResponse.statusCode()).isEqualTo(200);
  }

  @Test
  void testHeader() {
    kestrelResponse.header("name", "value");
    assertThat(helidonResponse.headerValues("name")).containsExactly("value");
  }

  @Test
  void testMultiValueHeadersAreAppendedNotOverwritten() {
    kestrelResponse.header("Set-Cookie", "a=1; HttpOnly");
    kestrelResponse.header("Set-Cookie", "b=2; HttpOnly");
    assertThat(helidonResponse.headerValues("Set-Cookie"))
        .containsExactly("a=1; HttpOnly", "b=2; HttpOnly");
  }

  @Test
  void testSendEmpty() {
    kestrelResponse.send();
    assertThat(helidonResponse.emptySendCount()).isEqualTo(1);
  }

  @Test
  void testSend() {
    kestrelResponse.send("body");
    assertThat(helidonResponse.sentStrings()).containsExactly("body");
  }

  @Test
  void testOk() {
    kestrelResponse.ok();
    assertThat(helidonResponse.statusCode()).isEqualTo(200);
    assertThat(helidonResponse.emptySendCount()).isEqualTo(1);
  }

  @Test
  void testOkWithBody() {
    kestrelResponse.ok("body");
    assertThat(helidonResponse.statusCode()).isEqualTo(200);
    assertThat(helidonResponse.sentStrings()).containsExactly("body");
  }

  @Test
  void testCreated() {
    kestrelResponse.created("/loc");
    assertThat(helidonResponse.statusCode()).isEqualTo(201);
    assertThat(helidonResponse.headerValues(HttpHeaderNames.LOCATION)).containsExactly("/loc");
    assertThat(helidonResponse.emptySendCount()).isEqualTo(1);
  }

  @Test
  void testNoContent() {
    kestrelResponse.noContent();
    assertThat(helidonResponse.statusCode()).isEqualTo(204);
    assertThat(helidonResponse.emptySendCount()).isEqualTo(1);
  }

  @Test
  void testNotFound() {
    kestrelResponse.notFound();
    assertThat(helidonResponse.statusCode()).isEqualTo(404);
    assertThat(helidonResponse.emptySendCount()).isEqualTo(1);
  }

  @Test
  void testNotFoundWithBody() {
    kestrelResponse.notFound("none");
    assertThat(helidonResponse.statusCode()).isEqualTo(404);
    assertThat(helidonResponse.sentStrings()).containsExactly("none");
  }

  @Test
  void testBadRequestWithBody() {
    kestrelResponse.badRequest("error");
    assertThat(helidonResponse.statusCode()).isEqualTo(400);
    assertThat(helidonResponse.sentStrings()).containsExactly("error");
  }

  @Test
  void testSendWithMediaWriterSetsContentTypeWritesAndClosesStream() {
    TrackableOutputStream out = new TrackableOutputStream();
    helidonResponse.outputStream(out);

    kestrelResponse.send("payload", writer("application/json"));

    assertThat(helidonResponse.headerValues(HttpHeaderNames.CONTENT_TYPE))
        .containsExactly("application/json");
    assertThat(out.isClosed()).isTrue();
    assertThat(out.toString(StandardCharsets.UTF_8)).isEqualTo("payload");
  }

  @Test
  void testSendWithNullOrBlankContentTypeSkipsHeader() {
    TrackableOutputStream nullTypeOut = new TrackableOutputStream();
    helidonResponse.outputStream(nullTypeOut);
    kestrelResponse.send("a", writer(null));
    assertThat(nullTypeOut.isClosed()).isTrue();
    assertThat(nullTypeOut.toString(StandardCharsets.UTF_8)).isEqualTo("a");

    TrackableOutputStream blankTypeOut = new TrackableOutputStream();
    helidonResponse.outputStream(blankTypeOut);
    kestrelResponse.send("b", writer("   "));
    assertThat(blankTypeOut.isClosed()).isTrue();
    assertThat(blankTypeOut.toString(StandardCharsets.UTF_8)).isEqualTo("b");

    assertThat(helidonResponse.hasAnyHeader()).isFalse();
  }

  @Test
  void testSendWithNullMediaWriterThrows() {
    assertThatThrownBy(() -> kestrelResponse.send("payload", null))
        .isInstanceOf(NullPointerException.class)
        .hasMessageContaining("writer");
  }

  @Test
  void testOkWithMediaWriter() {
    TrackableOutputStream out = new TrackableOutputStream();
    helidonResponse.outputStream(out);

    kestrelResponse.ok("ok-body", writer("application/json"));

    assertThat(helidonResponse.statusCode()).isEqualTo(200);
    assertThat(helidonResponse.headerValues(HttpHeaderNames.CONTENT_TYPE))
        .containsExactly("application/json");
    assertThat(out.isClosed()).isTrue();
    assertThat(out.toString(StandardCharsets.UTF_8)).isEqualTo("ok-body");
  }

  @Test
  void testCreatedWithMediaWriter() {
    TrackableOutputStream out = new TrackableOutputStream();
    helidonResponse.outputStream(out);

    kestrelResponse.created("created-body", writer("application/json"));

    assertThat(helidonResponse.statusCode()).isEqualTo(201);
    assertThat(helidonResponse.headerValues(HttpHeaderNames.CONTENT_TYPE))
        .containsExactly("application/json");
    assertThat(out.isClosed()).isTrue();
    assertThat(out.toString(StandardCharsets.UTF_8)).isEqualTo("created-body");
  }

  @Test
  void testCreatedWithMediaWriterAndLocation() {
    TrackableOutputStream out = new TrackableOutputStream();
    helidonResponse.outputStream(out);

    kestrelResponse.created("created-body", writer("application/json"), "/items/42");

    assertThat(helidonResponse.headerValues(HttpHeaderNames.LOCATION)).containsExactly("/items/42");
    assertThat(helidonResponse.statusCode()).isEqualTo(201);
    assertThat(helidonResponse.headerValues(HttpHeaderNames.CONTENT_TYPE))
        .containsExactly("application/json");
    assertThat(out.isClosed()).isTrue();
    assertThat(out.toString(StandardCharsets.UTF_8)).isEqualTo("created-body");
  }

  @Test
  void testNotFoundWithMediaWriter() {
    TrackableOutputStream out = new TrackableOutputStream();
    helidonResponse.outputStream(out);

    kestrelResponse.notFound("missing", writer("application/problem+json"));

    assertThat(helidonResponse.statusCode()).isEqualTo(404);
    assertThat(helidonResponse.headerValues(HttpHeaderNames.CONTENT_TYPE))
        .containsExactly("application/problem+json");
    assertThat(out.isClosed()).isTrue();
    assertThat(out.toString(StandardCharsets.UTF_8)).isEqualTo("missing");
  }

  @Test
  void testBadRequestWithMediaWriter() {
    TrackableOutputStream out = new TrackableOutputStream();
    helidonResponse.outputStream(out);

    kestrelResponse.badRequest("bad", writer("application/problem+json"));

    assertThat(helidonResponse.statusCode()).isEqualTo(400);
    assertThat(helidonResponse.headerValues(HttpHeaderNames.CONTENT_TYPE))
        .containsExactly("application/problem+json");
    assertThat(out.isClosed()).isTrue();
    assertThat(out.toString(StandardCharsets.UTF_8)).isEqualTo("bad");
  }

  @Test
  void testSendWithMediaWriterPropagatesRuntimeExceptionAndClosesStream() {
    TrackableOutputStream out = new TrackableOutputStream();
    helidonResponse.outputStream(out);
    MediaWriter<String> failingWriter = new FailingWriter();

    assertThatThrownBy(() -> kestrelResponse.send("x", failingWriter))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("write failed");
    assertThat(out.isClosed()).isTrue();
  }

  @Test
  void testSendWithMediaWriterWrapsCloseIoException() {
    TrackableOutputStream out =
        new TrackableOutputStream().failOnClose(new IOException("close error"));
    helidonResponse.outputStream(out);

    assertThatThrownBy(() -> kestrelResponse.send("ok", writer("application/json")))
        .isInstanceOf(MediaMappingException.class)
        .hasMessageContaining("Failed to write response body")
        .hasCauseInstanceOf(IOException.class);
  }

  private static MediaWriter<String> writer(String contentType) {
    return new StringWriter(contentType);
  }

  private record StringWriter(String contentType) implements MediaWriter<String> {

    @Override
    public void write(String value, OutputStream out) {
      try {
        out.write(value.getBytes(StandardCharsets.UTF_8));
      } catch (IOException e) {
        throw new IllegalStateException(e);
      }
    }
  }

  private static final class FailingWriter implements MediaWriter<String> {

    @Override
    public String contentType() {
      return "application/json";
    }

    @Override
    public void write(String value, OutputStream out) {
      throw new IllegalStateException("write failed");
    }
  }
}
