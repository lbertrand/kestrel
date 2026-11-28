package io.kestrel.helidon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import io.kestrel.exception.MediaMappingException;
import io.kestrel.http.HttpHeaderNames;
import io.kestrel.media.MediaWriter;

import io.helidon.http.Status;
import io.helidon.webserver.http.ServerResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
@org.jspecify.annotations.NullUnmarked
class HelidonKestrelResponseTest {

  @Mock private ServerResponse helidonResponse;

  private HelidonKestrelResponse kestrelResponse;

  @BeforeEach
  void setUp() {
    kestrelResponse = new HelidonKestrelResponse(helidonResponse);
  }

  @Test
  void testStatus() {
    assertThat(kestrelResponse.statusCode()).isEqualTo(200);
    kestrelResponse.status(202);
    assertThat(kestrelResponse.statusCode()).isEqualTo(202);
    verify(helidonResponse, times(1)).status(202);
  }

  @Test
  void testStatusCodeTracksConvenienceMethods() {
    when(helidonResponse.status(anyInt())).thenReturn(helidonResponse);
    when(helidonResponse.status(Status.OK_200)).thenReturn(helidonResponse);
    when(helidonResponse.status(Status.CREATED_201)).thenReturn(helidonResponse);
    when(helidonResponse.status(Status.NO_CONTENT_204)).thenReturn(helidonResponse);
    when(helidonResponse.status(Status.NOT_FOUND_404)).thenReturn(helidonResponse);
    when(helidonResponse.status(Status.BAD_REQUEST_400)).thenReturn(helidonResponse);
    when(helidonResponse.header(anyString(), anyString())).thenReturn(helidonResponse);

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
    verify(helidonResponse, times(1)).header("name", "value");
  }

  @Test
  void testSendEmpty() {
    kestrelResponse.send();
    verify(helidonResponse, times(1)).send();
  }

  @Test
  void testSend() {
    kestrelResponse.send("body");
    verify(helidonResponse, times(1)).send("body");
  }

  @Test
  void testOk() {
    when(helidonResponse.status(Status.OK_200)).thenReturn(helidonResponse);
    kestrelResponse.ok();
    verify(helidonResponse, times(1)).status(Status.OK_200);
    verify(helidonResponse, times(1)).send();
  }

  @Test
  void testOkWithBody() {
    when(helidonResponse.status(Status.OK_200)).thenReturn(helidonResponse);
    kestrelResponse.ok("body");
    verify(helidonResponse, times(1)).status(Status.OK_200);
    verify(helidonResponse, times(1)).send("body");
  }

  @Test
  void testCreated() {
    when(helidonResponse.status(Status.CREATED_201)).thenReturn(helidonResponse);
    when(helidonResponse.header(anyString(), anyString())).thenReturn(helidonResponse);
    kestrelResponse.created("/loc");
    verify(helidonResponse).status(Status.CREATED_201);
    verify(helidonResponse).header(HttpHeaderNames.LOCATION, "/loc");
  }

  @Test
  void testNoContent() {
    when(helidonResponse.status(Status.NO_CONTENT_204)).thenReturn(helidonResponse);
    kestrelResponse.noContent();
    verify(helidonResponse).status(Status.NO_CONTENT_204);
  }

  @Test
  void testNotFound() {
    when(helidonResponse.status(Status.NOT_FOUND_404)).thenReturn(helidonResponse);
    kestrelResponse.notFound();
    verify(helidonResponse).status(Status.NOT_FOUND_404);
  }

  @Test
  void testNotFoundWithBody() {
    when(helidonResponse.status(Status.NOT_FOUND_404)).thenReturn(helidonResponse);
    kestrelResponse.notFound("none");
    verify(helidonResponse).send("none");
  }

  @Test
  void testBadRequestWithBody() {
    when(helidonResponse.status(Status.BAD_REQUEST_400)).thenReturn(helidonResponse);
    kestrelResponse.badRequest("error");
    verify(helidonResponse).send("error");
  }

  @Test
  void testSendWithMediaWriterSetsContentTypeWritesAndClosesStream() throws IOException {
    ByteArrayOutputStream out = spy(new ByteArrayOutputStream());
    when(helidonResponse.outputStream()).thenReturn(out);

    kestrelResponse.send("payload", writer("application/json"));

    verify(helidonResponse).header(HttpHeaderNames.CONTENT_TYPE, "application/json");
    verify(out).close();
    assertThat(out.toString(StandardCharsets.UTF_8)).isEqualTo("payload");
  }

  @Test
  void testSendWithNullOrBlankContentTypeSkipsHeader() throws IOException {
    ByteArrayOutputStream nullTypeOut = spy(new ByteArrayOutputStream());
    when(helidonResponse.outputStream()).thenReturn(nullTypeOut);
    kestrelResponse.send("a", writer(null));
    verify(nullTypeOut).close();
    assertThat(nullTypeOut.toString(StandardCharsets.UTF_8)).isEqualTo("a");

    ByteArrayOutputStream blankTypeOut = spy(new ByteArrayOutputStream());
    when(helidonResponse.outputStream()).thenReturn(blankTypeOut);
    kestrelResponse.send("b", writer("   "));
    verify(blankTypeOut).close();
    assertThat(blankTypeOut.toString(StandardCharsets.UTF_8)).isEqualTo("b");

    verify(helidonResponse, never()).header(anyString(), anyString());
  }

  @Test
  void testSendWithNullMediaWriterThrows() {
    assertThatThrownBy(() -> kestrelResponse.send("payload", null))
        .isInstanceOf(NullPointerException.class)
        .hasMessageContaining("writer");
  }

  @Test
  void testOkWithMediaWriter() throws IOException {
    ByteArrayOutputStream out = spy(new ByteArrayOutputStream());
    when(helidonResponse.outputStream()).thenReturn(out);

    kestrelResponse.ok("ok-body", writer("application/json"));

    verify(helidonResponse).status(200);
    verify(helidonResponse).header(HttpHeaderNames.CONTENT_TYPE, "application/json");
    verify(out).close();
    assertThat(out.toString(StandardCharsets.UTF_8)).isEqualTo("ok-body");
  }

  @Test
  void testCreatedWithMediaWriter() throws IOException {
    ByteArrayOutputStream out = spy(new ByteArrayOutputStream());
    when(helidonResponse.outputStream()).thenReturn(out);

    kestrelResponse.created("created-body", writer("application/json"));

    verify(helidonResponse).status(201);
    verify(helidonResponse).header(HttpHeaderNames.CONTENT_TYPE, "application/json");
    verify(out).close();
    assertThat(out.toString(StandardCharsets.UTF_8)).isEqualTo("created-body");
  }

  @Test
  void testCreatedWithMediaWriterAndLocation() throws IOException {
    ByteArrayOutputStream out = spy(new ByteArrayOutputStream());
    when(helidonResponse.outputStream()).thenReturn(out);

    kestrelResponse.created("created-body", writer("application/json"), "/items/42");

    verify(helidonResponse).header(HttpHeaderNames.LOCATION, "/items/42");
    verify(helidonResponse).status(201);
    verify(helidonResponse).header(HttpHeaderNames.CONTENT_TYPE, "application/json");
    verify(out).close();
    assertThat(out.toString(StandardCharsets.UTF_8)).isEqualTo("created-body");
  }

  @Test
  void testNotFoundWithMediaWriter() throws IOException {
    ByteArrayOutputStream out = spy(new ByteArrayOutputStream());
    when(helidonResponse.outputStream()).thenReturn(out);

    kestrelResponse.notFound("missing", writer("application/problem+json"));

    verify(helidonResponse).status(404);
    verify(helidonResponse).header(HttpHeaderNames.CONTENT_TYPE, "application/problem+json");
    verify(out).close();
    assertThat(out.toString(StandardCharsets.UTF_8)).isEqualTo("missing");
  }

  @Test
  void testBadRequestWithMediaWriter() throws IOException {
    ByteArrayOutputStream out = spy(new ByteArrayOutputStream());
    when(helidonResponse.outputStream()).thenReturn(out);

    kestrelResponse.badRequest("bad", writer("application/problem+json"));

    verify(helidonResponse).status(400);
    verify(helidonResponse).header(HttpHeaderNames.CONTENT_TYPE, "application/problem+json");
    verify(out).close();
    assertThat(out.toString(StandardCharsets.UTF_8)).isEqualTo("bad");
  }

  @Test
  void testSendWithMediaWriterPropagatesRuntimeExceptionAndClosesStream() throws IOException {
    ByteArrayOutputStream out = spy(new ByteArrayOutputStream());
    when(helidonResponse.outputStream()).thenReturn(out);
    MediaWriter<String> failingWriter = new FailingWriter();

    assertThatThrownBy(() -> kestrelResponse.send("x", failingWriter))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("write failed");
    verify(out).close();
  }

  @Test
  void testSendWithMediaWriterWrapsCloseIoException() throws IOException {
    ByteArrayOutputStream out = spy(new ByteArrayOutputStream());
    doThrow(new IOException("close error")).when(out).close();
    when(helidonResponse.outputStream()).thenReturn(out);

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
