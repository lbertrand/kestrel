package io.kestrel.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import io.kestrel.KestrelResponse;
import io.kestrel.exception.PayloadTooLargeException;
import io.kestrel.media.MediaWriter;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class CapturingResponseTest {

  @Test
  void bufferingModeRespectsMaxBodyBytesLimit() {
    CapturingResponse capped = CapturingResponse.buffering(5);
    capped.status(201).header("X-Id", "1");
    assertThatThrownBy(() -> capped.send("123456"))
        .isInstanceOf(PayloadTooLargeException.class)
        .hasMessageContaining("5 bytes");

    CapturingResponse streamCapped = CapturingResponse.buffering(3);
    OutputStream out = streamCapped.outputStream();
    assertThatThrownBy(
            () -> {
              out.write('a');
              out.write("bcd".getBytes(StandardCharsets.UTF_8));
            })
        .isInstanceOf(PayloadTooLargeException.class);
  }

  @Test
  void passThroughPredicateForwardsHeadersAndBodyImmediately() {
    RecordingResponse delegate = new RecordingResponse();
    CapturingResponse response =
        CapturingResponse.wrapping(
            delegate,
            (name, value) ->
                HttpHeaderNames.CONTENT_TYPE.equalsIgnoreCase(name) && value.startsWith("image/"));

    response.status(200).header("X-Trace", "t1");
    response.header(HttpHeaderNames.CONTENT_TYPE, "image/png");
    assertThat(response.isPassThrough()).isTrue();
    response.send("png-bytes");

    assertThat(delegate.statusCode).isEqualTo(200);
    assertThat(delegate.lastHeader).isEqualTo("image/png");
    assertThat(delegate.sentText).isEqualTo("png-bytes");
  }

  private static final class RecordingResponse implements KestrelResponse {

    int statusCode = 200;
    String lastHeader;
    String sentText;
    final ByteArrayOutputStream out = new ByteArrayOutputStream();

    @Override
    public int statusCode() {
      return statusCode;
    }

    @Override
    public KestrelResponse status(int code) {
      this.statusCode = code;
      return this;
    }

    @Override
    public KestrelResponse header(String name, String value) {
      this.lastHeader = value;
      return this;
    }

    @Override
    public OutputStream outputStream() {
      return out;
    }

    @Override
    public void send() {}

    @Override
    public void send(String body) {
      this.sentText = body;
    }

    @Override
    public <T> void send(T body, MediaWriter<T> writer) {
      writer.write(body, out);
    }
  }
}
