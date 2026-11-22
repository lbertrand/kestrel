package io.kestrel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URL;
import java.net.URLClassLoader;
import java.time.Duration;
import java.util.Map;

import io.kestrel.exception.ConfigException;

import org.junit.jupiter.api.Test;

class ConfigTest {

  private record SampleConfig(String host, int port, Duration timeout) {
    static SampleConfig read(Config config, String prefix) {
      Config scoped = config.prefixed(prefix);
      return new SampleConfig(
          scoped.getString("host").orElse("localhost"),
          scoped.getInt("port").orElse(8080),
          scoped.getDuration("timeout").orElse(Duration.ofSeconds(5)));
    }
  }

  @Test
  void supportsTypedAccessors() {
    Config config =
        Config.fromMap(
            Map.of(
                "app.int", "42",
                "app.long", "9000000000",
                "app.double", "3.14",
                "app.boolTrue", "true",
                "app.boolFalse", "FALSE",
                "app.list", " alpha , beta ,, gamma "));

    assertThat(config.getInt("app.int")).hasValue(42);
    assertThat(config.getLong("app.long")).hasValue(9_000_000_000L);
    assertThat(config.getDouble("app.double")).hasValue(3.14);
    assertThat(config.getBoolean("app.boolTrue")).hasValue(true);
    assertThat(config.getBoolean("app.boolFalse")).hasValue(false);
    assertThat(config.getList("app.list")).hasValue(java.util.List.of("alpha", "beta", "gamma"));
    assertThat(Config.fromMap(Map.of("empty", "  ,  ")).getList("empty"))
        .hasValue(java.util.List.of());
    assertThat(config.getString("missing")).isEmpty();
    assertThat(config.getInt("missing")).isEmpty();
  }

  @Test
  void supportsIsoAndShorthandDurations() {
    Config config =
        Config.fromMap(
            Map.of(
                "d.iso", "PT15S",
                "d.ms", "500ms",
                "d.s", "10s",
                "d.m", "5m",
                "d.h", "2h",
                "d.d", "1d"));

    assertThat(config.getDuration("d.iso")).hasValue(Duration.ofSeconds(15));
    assertThat(config.getDuration("d.ms")).hasValue(Duration.ofMillis(500));
    assertThat(config.getDuration("d.s")).hasValue(Duration.ofSeconds(10));
    assertThat(config.getDuration("d.m")).hasValue(Duration.ofMinutes(5));
    assertThat(config.getDuration("d.h")).hasValue(Duration.ofHours(2));
    assertThat(config.getDuration("d.d")).hasValue(Duration.ofDays(1));
  }

  @Test
  void throwsConfigExceptionOnInvalidTypedValues() {
    Config bad =
        Config.fromMap(
            Map.of(
                "bad.int", "abc",
                "bad.long", "xyz",
                "bad.double", "nan?",
                "bad.bool", "yes",
                "bad.dur.blank", "   ",
                "bad.dur.unit", "10x",
                "bad.dur.num", "abcs"));

    assertThatThrownBy(() -> bad.getInt("bad.int"))
        .isInstanceOf(ConfigException.class)
        .hasMessageContaining("bad.int");
    assertThatThrownBy(() -> bad.getLong("bad.long"))
        .isInstanceOf(ConfigException.class)
        .hasMessageContaining("bad.long");
    assertThatThrownBy(() -> bad.getDouble("bad.double"))
        .isInstanceOf(ConfigException.class)
        .hasMessageContaining("bad.double");
    assertThatThrownBy(() -> bad.getBoolean("bad.bool"))
        .isInstanceOf(ConfigException.class)
        .hasMessageContaining("bad.bool");
    assertThatThrownBy(() -> bad.getDuration("bad.dur.blank"))
        .isInstanceOf(ConfigException.class)
        .hasMessageContaining("bad.dur.blank");
    assertThatThrownBy(() -> bad.getDuration("bad.dur.unit"))
        .isInstanceOf(ConfigException.class)
        .hasMessageContaining("bad.dur.unit");
    assertThatThrownBy(() -> bad.getDuration("bad.dur.num"))
        .isInstanceOf(ConfigException.class)
        .hasMessageContaining("bad.dur.num");
  }

  @Test
  void supportsPrefixedViewsAndConfigReaderBinding() {
    Config config =
        Config.fromMap(
            Map.of(
                "app.db.host", "db.internal",
                "app.db.port", "5432",
                "app.db.timeout", "250ms"));

    assertThat(config.prefixed("")).isSameAs(config);
    assertThat(config.prefixed("app.db.").getInt("port")).hasValue(5432);

    SampleConfig bound = config.read("app.db", SampleConfig::read);
    assertThat(bound).isEqualTo(new SampleConfig("db.internal", 5432, Duration.ofMillis(250)));

    assertThatThrownBy(() -> config.prefixed(null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> config.read(null, SampleConfig::read))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> config.read("app.db", null)).isInstanceOf(NullPointerException.class);
  }

  @Test
  void loadDiscoversDefaultConfigAndFallsBackToNoOp() throws Exception {
    assertThat(Config.load()).isInstanceOf(DefaultConfig.class);

    ClassLoader previous = Thread.currentThread().getContextClassLoader();
    try (var emptyLoader = new URLClassLoader(new URL[0], null)) {
      Thread.currentThread().setContextClassLoader(emptyLoader);
      assertThat(Config.load()).isInstanceOf(NoOpConfig.class);
    } finally {
      Thread.currentThread().setContextClassLoader(previous);
    }
  }
}
