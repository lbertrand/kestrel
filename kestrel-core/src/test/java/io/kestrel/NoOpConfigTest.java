package io.kestrel;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class NoOpConfigTest {

  private final NoOpConfig config = new NoOpConfig();

  @Test
  void getString() {
    assertThat(config.getString("any.key")).isEmpty();
  }

  @Test
  void getInt() {
    assertThat(config.getInt("any.key")).isEmpty();
  }

  @Test
  void getLong() {
    assertThat(config.getLong("any.key")).isEmpty();
  }
}
