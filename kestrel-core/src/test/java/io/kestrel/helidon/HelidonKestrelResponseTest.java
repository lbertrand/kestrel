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
  void testSendWithMediaWriterSetsContentTypeAndSendsBufferedSingleFrame() {
    TrackableOutputStream out = new TrackableOutputStream();
    helidonResponse.outputStream(out);

    kestrelResponse.send("payload", writer("application/json"));

    assertThat(helidonResponse.headerValues(HttpHeaderNames.CONTENT_TYPE))
        .containsExactly("application/json");
    assertThat(helidonResponse.sentStrings()).containsExactly("payload");
    assertThat(out.isClosed()).isFalse();
  }

  @Test
  void testSendWithNullOrBlankContentTypeSkipsHeader() {
    kestrelResponse.send("a", writer(null));
    kestrelResponse.send("b", writer("   "));

    assertThat(helidonResponse.sentStrings()).containsExactly("a", "b");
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
    kestrelResponse.ok("ok-body", writer("application/json"));

    assertThat(helidonResponse.statusCode()).isEqualTo(200);
    assertThat(helidonResponse.headerValues(HttpHeaderNames.CONTENT_TYPE))
        .containsExactly("application/json");
    assertThat(helidonResponse.sentStrings()).containsExactly("ok-body");
  }

  @Test
  void testCreatedWithMediaWriter() {
    kestrelResponse.created("created-body", writer("application/json"));

    assertThat(helidonResponse.statusCode()).isEqualTo(201);
    assertThat(helidonResponse.headerValues(HttpHeaderNames.CONTENT_TYPE))
        .containsExactly("application/json");
    assertThat(helidonResponse.sentStrings()).containsExactly("created-body");
  }

  @Test
  void testCreatedWithMediaWriterAndLocation() {
    kestrelResponse.created("created-body", writer("application/json"), "/items/42");

    assertThat(helidonResponse.headerValues(HttpHeaderNames.LOCATION)).containsExactly("/items/42");
    assertThat(helidonResponse.statusCode()).isEqualTo(201);
    assertThat(helidonResponse.headerValues(HttpHeaderNames.CONTENT_TYPE))
        .containsExactly("application/json");
    assertThat(helidonResponse.sentStrings()).containsExactly("created-body");
  }

  @Test
  void testNotFoundWithMediaWriter() {
    kestrelResponse.notFound("missing", writer("application/problem+json"));

    assertThat(helidonResponse.statusCode()).isEqualTo(404);
    assertThat(helidonResponse.headerValues(HttpHeaderNames.CONTENT_TYPE))
        .containsExactly("application/problem+json");
    assertThat(helidonResponse.sentStrings()).containsExactly("missing");
  }

  @Test
  void testBadRequestWithMediaWriter() {
    kestrelResponse.badRequest("bad", writer("application/problem+json"));

    assertThat(helidonResponse.statusCode()).isEqualTo(400);
    assertThat(helidonResponse.headerValues(HttpHeaderNames.CONTENT_TYPE))
        .containsExactly("application/problem+json");
    assertThat(helidonResponse.sentStrings()).containsExactly("bad");
  }

  @Test
  void testSendByteArrayVariants() {
    kestrelResponse.send("hello".getBytes(StandardCharsets.UTF_8));
    kestrelResponse.send("xxworldyy".getBytes(StandardCharsets.UTF_8), 2, 5);
    kestrelResponse.send(new byte[0]);

    assertThat(helidonResponse.sentStrings()).containsExactly("hello", "world");
    assertThat(helidonResponse.emptySendCount()).isEqualTo(1);
  }

  @Test
  void testSendWithMediaWriterLargePayloadSpillsToOutputStream() {
    TrackableOutputStream out = new TrackableOutputStream();
    helidonResponse.outputStream(out);
    String large = "x".repeat(70_000);

    kestrelResponse.send(large, writer("application/json"));

    assertThat(out.isClosed()).isTrue();
    assertThat(out.toString(StandardCharsets.UTF_8)).isEqualTo(large);
    assertThat(helidonResponse.sentStrings()).isEmpty();
  }

  @Test
  void testSendWithMediaWriterPropagatesRuntimeExceptionWithoutOpeningStream() {
    TrackableOutputStream out = new TrackableOutputStream();
    helidonResponse.outputStream(out);
    MediaWriter<String> failingWriter = new FailingWriter();

    assertThatThrownBy(() -> kestrelResponse.send("x", failingWriter))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("write failed");
    assertThat(out.isClosed()).isFalse();
    assertThat(helidonResponse.isSent()).isFalse();
  }

  @Test
  void testSendWithMediaWriterWrapsSpillCloseIoException() {
    TrackableOutputStream out =
        new TrackableOutputStream().failOnClose(new IOException("close error"));
    helidonResponse.outputStream(out);
    String large = "y".repeat(70_000);

    assertThatThrownBy(() -> kestrelResponse.send(large, writer("application/json")))
        .isInstanceOf(MediaMappingException.class)
        .hasMessageContaining("Failed to write response body")
        .hasCauseInstanceOf(IOException.class);
  }

  @Test
  void testSpillingBufferHandlesSingleByteZeroLenExact64KFlushAndAbortOnError() throws Exception {
    // 1. Exact 64 KiB via single-byte writes + flush() before spill -> stays buffered
    int exactLimit = 64 * 1024;
    helidonResponse = new FakeServerResponse();
    kestrelResponse = new HelidonKestrelResponse(helidonResponse);
    TrackableOutputStream unusedOut = new TrackableOutputStream();
    helidonResponse.outputStream(unusedOut);

    kestrelResponse.send(
        "ignored",
        new MediaWriter<>() {
          @Override
          public String contentType() {
            return "text/plain";
          }

          @Override
          public void write(String value, OutputStream out) {
            try {
              out.write(new byte[4], 0, 0);
              for (int i = 0; i < exactLimit; i++) {
                out.write('a' + (i % 26));
              }
              out.flush();
            } catch (IOException e) {
              throw new IllegalStateException(e);
            }
          }
        });
    assertThat(unusedOut.isClosed()).isFalse();
    assertThat(helidonResponse.sentStrings()).hasSize(1);
    assertThat(helidonResponse.sentStrings().getFirst()).hasSize(exactLimit);

    // 2. Single-byte spill at 65,537th byte + subsequent single-byte, chunk, and flush()
    var flushCount = new java.util.concurrent.atomic.AtomicInteger();
    var closed = new java.util.concurrent.atomic.AtomicBoolean();
    var spilledBytes = new java.io.ByteArrayOutputStream();
    OutputStream countingOut =
        new OutputStream() {
          @Override
          public void write(int b) {
            spilledBytes.write(b);
          }

          @Override
          public void write(byte[] b, int off, int len) {
            spilledBytes.write(b, off, len);
          }

          @Override
          public void flush() {
            flushCount.incrementAndGet();
          }

          @Override
          public void close() {
            closed.set(true);
          }
        };
    helidonResponse = new FakeServerResponse().outputStream(countingOut);
    kestrelResponse = new HelidonKestrelResponse(helidonResponse);
    kestrelResponse.send(
        "spill",
        new MediaWriter<>() {
          @Override
          public String contentType() {
            return "text/plain";
          }

          @Override
          public void write(String value, OutputStream out) {
            try {
              out.write(new byte[exactLimit]);
              out.write('Z');
              out.write('!');
              out.write("TAIL".getBytes(StandardCharsets.UTF_8));
              out.flush();
            } catch (IOException e) {
              throw new IllegalStateException(e);
            }
          }
        });
    assertThat(closed).isTrue();
    assertThat(flushCount.get()).isEqualTo(1);
    assertThat(spilledBytes.size()).isEqualTo(exactLimit + 6);

    // 3. Writer writing 0 bytes -> helidonResponse.send()
    helidonResponse = new FakeServerResponse();
    kestrelResponse = new HelidonKestrelResponse(helidonResponse);
    kestrelResponse.send(
        "empty",
        new MediaWriter<>() {
          @Override
          public String contentType() {
            return "text/plain";
          }

          @Override
          public void write(String value, OutputStream out) {}
        });
    assertThat(helidonResponse.emptySendCount()).isEqualTo(1);

    // 4. Writer throws AFTER spilling, with close() also failing -> original exception preserved
    TrackableOutputStream failCloseOut =
        new TrackableOutputStream().failOnClose(new IOException("close-ignored"));
    helidonResponse = new FakeServerResponse().outputStream(failCloseOut);
    kestrelResponse = new HelidonKestrelResponse(helidonResponse);
    assertThatThrownBy(
            () ->
                kestrelResponse.send(
                    "boom",
                    new MediaWriter<>() {
                      @Override
                      public String contentType() {
                        return "text/plain";
                      }

                      @Override
                      public void write(String value, OutputStream out) {
                        try {
                          out.write(new byte[exactLimit + 10]);
                        } catch (IOException e) {
                          throw new IllegalStateException(e);
                        }
                        throw new IllegalArgumentException("writer-boom");
                      }
                    }))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("writer-boom");
    assertThat(failCloseOut.size()).isEqualTo(exactLimit + 10);

    // 5. Bounds checks on send(byte[], int, int)
    assertThatThrownBy(() -> kestrelResponse.send((byte[]) null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> kestrelResponse.send(new byte[4], 2, 3))
        .isInstanceOf(IndexOutOfBoundsException.class);
  }

  @Test
  void testKestrelResponseInterfaceDefaultByteArraySendMethods() {
    var out = new TrackableOutputStream();
    var emptyCount = new java.util.concurrent.atomic.AtomicInteger();
    io.kestrel.KestrelResponse custom =
        new io.kestrel.KestrelResponse() {
          @Override
          public io.kestrel.KestrelResponse status(int code) {
            return this;
          }

          @Override
          public io.kestrel.KestrelResponse header(String name, String value) {
            return this;
          }

          @Override
          public OutputStream outputStream() {
            return out;
          }

          @Override
          public void send() {
            emptyCount.incrementAndGet();
          }

          @Override
          public void send(String body) {}

          @Override
          public <T> void send(T body, MediaWriter<T> writer) {}
        };

    custom.send(new byte[0]);
    assertThat(emptyCount.get()).isEqualTo(1);
    assertThat(out.isClosed()).isFalse();

    custom.send("xxabcxx".getBytes(StandardCharsets.UTF_8), 2, 3);
    assertThat(out.isClosed()).isTrue();
    assertThat(out.toString(StandardCharsets.UTF_8)).isEqualTo("abc");

    assertThatThrownBy(() -> custom.send((byte[]) null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> custom.send(new byte[2], 1, 2))
        .isInstanceOf(IndexOutOfBoundsException.class);

    io.kestrel.KestrelResponse failing =
        new io.kestrel.KestrelResponse() {
          @Override
          public io.kestrel.KestrelResponse status(int code) {
            return this;
          }

          @Override
          public io.kestrel.KestrelResponse header(String name, String value) {
            return this;
          }

          @Override
          public OutputStream outputStream() {
            return new OutputStream() {
              @Override
              public void write(int b) throws IOException {
                throw new IOException("io-fail");
              }
            };
          }

          @Override
          public void send() {}

          @Override
          public void send(String body) {}

          @Override
          public <T> void send(T body, MediaWriter<T> writer) {}
        };
    assertThatThrownBy(() -> failing.send("hi".getBytes(StandardCharsets.UTF_8)))
        .isInstanceOf(MediaMappingException.class)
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
