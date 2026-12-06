package io.kestrel.aot.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.junit.jupiter.api.Test;

class DurationSupportTest {

  @Test
  void parsesValidDurationsAndRejectsInvalidInputs() {
    assertThat(DurationSupport.parsePositive("PT5S", "lease")).isEqualTo(Duration.ofSeconds(5));
    assertThat(DurationSupport.parsePositiveMillis("PT0.05S", "poll"))
        .isEqualTo(Duration.ofMillis(50));
    assertThat(DurationSupport.parseNonNegative("PT0S", "wait")).isEqualTo(Duration.ZERO);

    assertThatThrownBy(() -> DurationSupport.parsePositive(" ", "lease"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> DurationSupport.parsePositive("not-iso", "lease"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> DurationSupport.parsePositive("PT0S", "lease"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> DurationSupport.parsePositiveMillis("PT0.0001S", "poll"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> DurationSupport.parseNonNegative("-PT1S", "wait"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void formatsCompileTimeDurationLiterals() {
    assertThat(DurationSupport.toCodeBlock(Duration.ZERO).toString())
        .isEqualTo("java.time.Duration.ZERO");
    assertThat(DurationSupport.toCodeBlock(Duration.ofSeconds(30)).toString())
        .isEqualTo("java.time.Duration.ofSeconds(30L)");
    assertThat(DurationSupport.toCodeBlock(Duration.ofMillis(250)).toString())
        .isEqualTo("java.time.Duration.ofMillis(250L)");
    assertThat(DurationSupport.toCodeBlock(Duration.ofNanos(500)).toString())
        .isEqualTo("java.time.Duration.ofNanos(500L)");
    assertThat(DurationSupport.toCodeBlock(Duration.ofSeconds(2, 500)).toString())
        .isEqualTo("java.time.Duration.ofNanos(2000000500L)");
  }
}
