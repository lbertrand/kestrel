package io.kestrel.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import io.kestrel.exception.PayloadTooLargeException;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class MultipartParserBoundaryTest {

  private static ByteArrayInputStream bytes(String s) {
    return new ByteArrayInputStream(s.getBytes(StandardCharsets.ISO_8859_1));
  }

  @Test
  void enforcesBoundaryLengthCharClassesAndMaxBounds() {
    assertThatThrownBy(
            () -> MultipartParser.parse("multipart/form-data; boundary=b", bytes(""), 0, 1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> MultipartParser.parse("multipart/form-data; boundary=b", bytes(""), 10, 0))
        .isInstanceOf(IllegalArgumentException.class);

    // Boundary lengths: 1 and 70 valid; 0 and 71 invalid
    assertThat(
            MultipartParser.parse("multipart/form-data; boundary=a", bytes("--a--"), 5, 1).parts())
        .isEmpty();
    String b70 = "aAzZ09'()+_,-./:=? " + "b".repeat(51);
    assertThat(b70).hasSize(70);
    assertThat(
            MultipartParser.parse(
                    "multipart/form-data; boundary=\"" + b70 + "\"",
                    bytes("--" + b70 + "--"),
                    100,
                    1)
                .parts())
        .isEmpty();
    assertThatThrownBy(
            () ->
                MultipartParser.parse(
                    "multipart/form-data; boundary=" + "a".repeat(71), bytes("--a--"), 100, 1))
        .isInstanceOf(IllegalArgumentException.class);

    // Trailing space and disallowed punctuation in boundary rejected
    assertThatThrownBy(
            () ->
                MultipartParser.parse(
                    "multipart/form-data; boundary=\"abc \"", bytes("--abc --"), 100, 1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                MultipartParser.parse(
                    "multipart/form-data; boundary=abc!def", bytes("--abc!def--"), 100, 1))
        .isInstanceOf(IllegalArgumentException.class);

    // Exact maxTotalBytes (5 for "--b--") succeeds while 4 throws
    assertThatThrownBy(
            () -> MultipartParser.parse("multipart/form-data; boundary=b", bytes("--b--"), 4, 1))
        .isInstanceOf(PayloadTooLargeException.class);
  }

  @Test
  void enforcesMaxPartsAndPartHeaderSizeBounds() {
    String twoParts =
        "--b\r\nContent-Disposition: form-data; name=\"p1\"\r\n\r\nv1\r\n"
            + "--b\r\nContent-Disposition: form-data; name=\"p2\"\r\n\r\nv2\r\n"
            + "--b--\r\n";
    assertThat(
            MultipartParser.parse("multipart/form-data; boundary=b", bytes(twoParts), 4096, 2)
                .parts())
        .hasSize(2);
    assertThatThrownBy(
            () ->
                MultipartParser.parse("multipart/form-data; boundary=b", bytes(twoParts), 4096, 1))
        .isInstanceOf(PayloadTooLargeException.class);

    String longHeaders =
        "--b\r\nContent-Disposition: form-data; name=\"p1\"\r\nX-Pad: "
            + "x".repeat(65_536)
            + "\r\n\r\nv1\r\n--b--\r\n";
    assertThatThrownBy(
            () ->
                MultipartParser.parse(
                    "multipart/form-data; boundary=b", bytes(longHeaders), 128_000, 1))
        .isInstanceOf(PayloadTooLargeException.class);

    assertThatThrownBy(
            () ->
                MultipartParser.parse(
                    "multipart/form-data; boundary=b\u007F", bytes("--b--"), 100, 1))
        .isInstanceOf(IllegalArgumentException.class);
    String emptyName = "--b\r\nContent-Disposition: form-data; name=\"\"\r\n\r\nv1\r\n--b--\r\n";
    assertThatThrownBy(
            () ->
                MultipartParser.parse("multipart/form-data; boundary=b", bytes(emptyName), 4096, 1))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void handlesMidLineBoundaryMissingClosingBoundaryEscapedQuotesAndLfOnly() {
    String midLine =
        "--b\r\nContent-Disposition: form-data; name=\"p\"\r\n\r\nhello--b\r\n--b--\r\n";
    var form = MultipartParser.parse("multipart/form-data; boundary=b", bytes(midLine), 4096, 1);
    assertThat(form.parts()).hasSize(1);
    assertThat(form.parts().getFirst().asString()).isEqualTo("hello--b");
    assertThat(form.parts().getFirst().filename()).isNull();

    String unclosed = "--b\r\nContent-Disposition: form-data; name=\"p\"\r\n\r\nv1\r\n";
    assertThatThrownBy(
            () ->
                MultipartParser.parse("multipart/form-data; boundary=b", bytes(unclosed), 4096, 1))
        .isInstanceOf(IllegalArgumentException.class);

    String escapedAndLf =
        "--b\nContent-Disposition: form-data; name=\"a\\\"b;c\"; filename=\"f.txt\"\n\nbody\n--b--";
    var parsed =
        MultipartParser.parse("multipart/form-data; boundary=b", bytes(escapedAndLf), 4096, 1);
    assertThat(parsed.parts().getFirst().name()).isEqualTo("a\\\"b;c");
    assertThat(parsed.parts().getFirst().filename()).contains("f.txt");
    assertThat(parsed.parts().getFirst().asString()).isEqualTo("body");
  }
}
