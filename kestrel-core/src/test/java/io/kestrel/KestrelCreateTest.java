package io.kestrel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URL;
import java.net.URLClassLoader;

import org.junit.jupiter.api.Test;

class KestrelCreateTest {

  @Test
  void testCreate() {
    KestrelBuilder builder = Kestrel.create();
    assertThat(builder).isNotNull();
    assertThat(builder.getClass().getName()).contains("HelidonKestrelBuilder");
  }

  @Test
  void testCreateFailure() {
    ClassLoader emptyLoader = new URLClassLoader(new URL[0], null);
    Thread.currentThread().setContextClassLoader(emptyLoader);
    try {
      assertThatThrownBy(Kestrel::create)
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("No KestrelBuilder implementation found.");
    } finally {
      Thread.currentThread().setContextClassLoader(KestrelCreateTest.class.getClassLoader());
    }
  }
}
