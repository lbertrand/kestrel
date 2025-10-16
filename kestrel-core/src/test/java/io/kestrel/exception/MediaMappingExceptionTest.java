package io.kestrel.exception;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class MediaMappingExceptionTest {

  @Test
  void testException() {
    Throwable cause = new RuntimeException("root cause");
    MediaMappingException ex = new MediaMappingException("message", cause);

    assertThat(ex.getMessage()).isEqualTo("message");
    assertThat(ex.getCause()).isEqualTo(cause);
  }
}
