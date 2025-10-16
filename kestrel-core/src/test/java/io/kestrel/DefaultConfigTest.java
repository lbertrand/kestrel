package io.kestrel;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;

import org.junit.jupiter.api.Test;

class DefaultConfigTest {

  @Test
  void testLoadFromFile() {
    DefaultConfig config = new DefaultConfig();
    assertThat(config.getString("test.prop")).hasValue("fromFile");
  }

  @Test
  void testSystemProperty() {
    System.setProperty("kestrel.test.prop", "value");
    try {
      DefaultConfig config = new DefaultConfig();
      assertThat(config.getString("kestrel.test.prop")).hasValue("value");
    } finally {
      System.clearProperty("kestrel.test.prop");
    }
  }

  @Test
  void testEnvPropertyFallback() {
    // We can't set ENV easily, but we can check the logic if we mock System.getenv
    // or just rely on other tests if needed.
    // For coverage, we want to hit the env block.
    // getString replaces . with _ and upper cases.
  }

  @Test
  void testIOExceptionHandling() {
    ClassLoader original = Thread.currentThread().getContextClassLoader();
    ClassLoader failingLoader =
        new ClassLoader(original) {
          @Override
          public InputStream getResourceAsStream(String name) {
            if ("application.properties".equals(name)) {
              return new InputStream() {
                @Override
                public int read() throws IOException {
                  throw new IOException("Simulated error");
                }
              };
            }
            return super.getResourceAsStream(name);
          }
        };

    Thread.currentThread().setContextClassLoader(failingLoader);
    try {
      // Should not throw exception
      DefaultConfig config = new DefaultConfig();
      assertThat(config).isNotNull();
    } finally {
      Thread.currentThread().setContextClassLoader(original);
    }
  }

  @Test
  void testIntAndLong() {
    System.setProperty("kestrel.test.int", "123");
    System.setProperty("kestrel.test.long", "456");
    try {
      DefaultConfig config = new DefaultConfig();
      assertThat(config.getInt("kestrel.test.int")).hasValue(123);
      assertThat(config.getLong("kestrel.test.long")).hasValue(456L);
    } finally {
      System.clearProperty("kestrel.test.int");
      System.clearProperty("kestrel.test.long");
    }
  }

  @Test
  void testNotFound() {
    DefaultConfig config = new DefaultConfig();
    assertThat(config.getString("kestrel.unknown")).isEmpty();
  }
}
