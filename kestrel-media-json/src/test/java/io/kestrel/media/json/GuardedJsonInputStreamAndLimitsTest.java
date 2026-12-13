package io.kestrel.media.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import io.kestrel.exception.MediaMappingException;
import io.kestrel.exception.PayloadTooLargeException;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class GuardedJsonInputStreamAndLimitsTest {

  private static GuardedJsonInputStream stream(byte[] bytes, int maxBytes, int maxDepth) {
    return new GuardedJsonInputStream(new ByteArrayInputStream(bytes), maxBytes, maxDepth);
  }

  private static GuardedJsonInputStream stream(String s, int maxBytes, int maxDepth) {
    return stream(s.getBytes(StandardCharsets.UTF_8), maxBytes, maxDepth);
  }

  @Test
  void singleByteReadEnforcesSizeDepthAndReturnsExactBytesIncludingZero() throws IOException {
    try (var in = stream(new byte[] {'{', 0, '}'}, 3, 1)) {
      assertThat(in.read()).isEqualTo('{');
      assertThat(in.read()).isZero();
      assertThat(in.read()).isEqualTo('}');
      assertThat(in.read()).isEqualTo(-1);
    }

    try (var sizeIn = stream("abc", 2, 1)) {
      assertThat(sizeIn.read()).isEqualTo('a');
      assertThat(sizeIn.read()).isEqualTo('b');
      assertThatThrownBy(sizeIn::read).isInstanceOf(PayloadTooLargeException.class);
    }

    try (var depthIn = stream("[[", 10, 1)) {
      assertThat(depthIn.read()).isEqualTo('[');
      assertThatThrownBy(depthIn::read).isInstanceOf(MediaMappingException.class);
    }
  }

  @Test
  void chunkedReadEnforcesExactByteBudgetZeroLengthAndNestingBoundaries() throws IOException {
    try (var exact = stream("1234", 4, 1)) {
      byte[] buf = new byte[2];
      assertThat(exact.read(buf, 0, 2)).isEqualTo(2);
      assertThat(exact.read(buf, 0, 0)).isZero();
      assertThat(exact.read(buf, 0, 2)).isEqualTo(2);
      assertThat(exact.read(buf, 0, 2)).isEqualTo(-1);
    }

    try (var zeroBudget = stream("a", 0, 1)) {
      byte[] buf = new byte[2];
      assertThat(zeroBudget.read(buf, 0, 0)).isZero();
    }

    try (var over = stream("12345", 4, 1)) {
      byte[] buf = new byte[2];
      assertThat(over.read(buf, 0, 2)).isEqualTo(2);
      assertThat(over.read(buf, 0, 2)).isEqualTo(2);
      assertThatThrownBy(() -> over.read(buf, 0, 1)).isInstanceOf(PayloadTooLargeException.class);
    }

    try (var depthOk = stream("[[]]", 10, 2)) {
      assertThat(depthOk.readAllBytes()).hasSize(4);
    }
    try (var depthBad = stream("[[[]]]", 10, 2)) {
      assertThatThrownBy(depthBad::readAllBytes).isInstanceOf(MediaMappingException.class);
    }
    try (var siblings = stream("{}{}[]", 10, 1)) {
      assertThat(siblings.readAllBytes()).hasSize(6);
    }
    try (var unmatchedClose = stream("}[[", 10, 1)) {
      assertThatThrownBy(unmatchedClose::readAllBytes).isInstanceOf(MediaMappingException.class);
    }
    try (var quotedEscaped = stream("\"{\\\"{}\"", 20, 1)) {
      assertThat(quotedEscaped.readAllBytes()).hasSize(7);
    }
  }

  @Test
  void jsonCodecWithLimitsValidatesPositiveBounds() {
    JsonCodec<String> codec = JsonCodec.of(String.class);
    assertThatThrownBy(() -> codec.withLimits(0, 1)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> codec.withLimits(1, 0)).isInstanceOf(IllegalArgumentException.class);
    assertThat(codec.withLimits(1, 1)).isNotNull();
  }
}
