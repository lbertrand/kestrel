package io.kestrel;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class NoOpConfigTest {

  private final NoOpConfig config = new NoOpConfig();

  @Test
  void returnsEmptyForAllTypedAccessors() {
    assertThat(config.getString("any.key")).isEmpty();
    assertThat(config.getInt("any.key")).isEmpty();
    assertThat(config.getLong("any.key")).isEmpty();
    assertThat(config.getDouble("any.key")).isEmpty();
    assertThat(config.getBoolean("any.key")).isEmpty();
    assertThat(config.getDuration("any.key")).isEmpty();
    assertThat(config.getList("any.key")).isEmpty();
  }
}
