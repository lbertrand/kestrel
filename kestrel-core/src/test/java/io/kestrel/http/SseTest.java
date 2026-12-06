package io.kestrel.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import io.kestrel.Kestrel;
import io.kestrel.media.MediaWriter;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class SseTest {

  private @Nullable Kestrel server;

  @AfterEach
  void tearDown() {
    if (server != null) {
      server.stop();
    }
  }

  @Test
  void formatsSseEventsAndHandlesEmitterLifecycle() {
    SseEvent rich =
        SseEvent.builder("line1\r\nline2\nline3")
            .id("42")
            .event("token")
            .retry(Duration.ofMillis(1500))
            .build();
    assertThat(rich.formatFrame())
        .isEqualTo("id: 42\nevent: token\nretry: 1500\ndata: line1\ndata: line2\ndata: line3\n\n");

    assertThatThrownBy(() -> SseEvent.builder("d").id("bad\nid").build())
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> SseEvent.of("bad\revent", "d"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> SseEvent.builder("d").retry(Duration.ofMillis(-1)).build())
        .isInstanceOf(IllegalArgumentException.class);

    ByteArrayOutputStream out = new ByteArrayOutputStream();
    SseEmitter emitter = SseEmitter.of(out);
    assertThat(emitter.isClosed()).isFalse();
    emitter.comment("keepalive\nline2");
    emitter.send(SseEvent.data("hello"));
    MediaWriter<String> jsonWriter =
        new MediaWriter<>() {
          @Override
          public String contentType() {
            return "application/json";
          }

          @Override
          public void write(String value, OutputStream target) {
            try {
              target.write(("{\"v\":\"" + value + "\"}").getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
              throw new IllegalStateException(e);
            }
          }
        };
    emitter.sendJson("msg", jsonWriter);
    emitter.sendJson("update", "world", jsonWriter);
    emitter.close();
    assertThat(emitter.isClosed()).isTrue();
    // Idempotent close
    emitter.close();

    assertThat(out.toString(StandardCharsets.UTF_8))
        .contains(": keepalive\n: line2\n\n")
        .contains("data: hello\n\n")
        .contains("data: {\"v\":\"msg\"}\n\n")
        .contains("event: update\ndata: {\"v\":\"world\"}\n\n");

    assertThatThrownBy(() -> emitter.send(SseEvent.data("after")))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void marksEmitterClosedOnDisconnectAndStreamsOverLiveServer() throws Exception {
    var streamClosed = new java.util.concurrent.atomic.AtomicBoolean();
    OutputStream failingOut =
        new OutputStream() {
          @Override
          public void write(int b) throws IOException {
            throw new IOException("Broken pipe");
          }

          @Override
          public void write(byte[] b, int off, int len) throws IOException {
            throw new IOException("Broken pipe");
          }

          @Override
          public void close() {
            streamClosed.set(true);
          }
        };
    SseEmitter failing = SseEmitter.of(failingOut);
    failing.send(SseEvent.data("x"));
    assertThat(failing.isClosed()).isTrue();
    assertThat(streamClosed.get()).isTrue();

    server =
        Kestrel.create()
            .port(0)
            .routes(
                r ->
                    r.get(
                        "/events",
                        (req, res) ->
                            res.sse(
                                sse -> {
                                  sse.comment("ping");
                                  sse.send(SseEvent.of("tick", "1"));
                                  sse.send(SseEvent.data("2"));
                                })))
            .start();

    HttpClient client = HttpClient.newHttpClient();
    HttpRequest req =
        HttpRequest.newBuilder()
            .uri(URI.create("http://localhost:" + server.actualPort() + "/events"))
            .GET()
            .build();
    HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString());
    assertThat(resp.statusCode()).isEqualTo(200);
    assertThat(resp.headers().firstValue(HttpHeaderNames.CONTENT_TYPE))
        .hasValueSatisfying(ct -> assertThat(ct).contains("text/event-stream"));
    assertThat(resp.body()).contains(": ping\n\n").contains("event: tick\ndata: 1\n\ndata: 2\n\n");
  }
}
