package io.kestrel.media;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class MediaContextTest {

  @Test
  void testCreate() {
    MediaContext context = MediaContext.create();
    assertThat(context).isNotNull().isInstanceOf(DefaultMediaContext.class);
  }

  @Test
  void testCreateWithClassLoader() {
    MediaContext context = MediaContext.create(Thread.currentThread().getContextClassLoader());
    assertThat(context).isNotNull().isInstanceOf(DefaultMediaContext.class);
  }
}
