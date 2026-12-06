package io.kestrel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import io.kestrel.exception.ConfigException;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class ConfigTest {

  private static final class ReloadableMapConfig implements Config {
    private final AtomicReference<Map<String, String>> entries;
    private final CopyOnWriteArrayList<Consumer<Config>> listeners = new CopyOnWriteArrayList<>();

    private ReloadableMapConfig(Map<String, String> initial) {
      this.entries = new AtomicReference<>(Map.copyOf(initial));
    }

    @Override
    public Optional<String> getString(String key) {
      return Optional.ofNullable(entries.get().get(key));
    }

    @Override
    public Subscription onChange(Consumer<Config> listener) {
      listeners.add(listener);
      return () -> listeners.remove(listener);
    }

    void update(Map<String, String> next) {
      entries.set(Map.copyOf(next));
      Config snapshot = Config.fromMap(next);
      for (Consumer<Config> listener : listeners) {
        listener.accept(snapshot);
      }
    }
  }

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
  void loadReturnsDefaultConfigDirectly() {
    assertThat(Config.load()).isInstanceOf(DefaultConfig.class);
  }

  @Test
  void staticConfigRefSupportsNoOpListenersCloseAndValidation() {
    ConfigRef<String> ref = ConfigRef.of("constant");
    assertThat(ref.get()).isEqualTo("constant");
    try (Config.Subscription sub = ref.onUpdate(v -> {})) {
      assertThat(sub).isNotNull();
    }
    ref.close();

    assertThatThrownBy(() -> ConfigRef.of(null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> ref.onUpdate(null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> Config.fromMap(Map.of()).onChange(null))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  void watchSupportsAtomicRefreshFailSafeRetentionUnsubscribeAndClose() {
    assertThatThrownBy(
            () -> Config.fromMap(Map.of("app.db.port", "bad")).watch("app.db", SampleConfig::read))
        .isInstanceOf(ConfigException.class);

    ReloadableMapConfig config =
        new ReloadableMapConfig(Map.of("app.db.host", "db1", "app.db.port", "5432"));
    ConfigRef<SampleConfig> ref = config.watch("app.db", SampleConfig::read);
    assertThat(ref.get()).isEqualTo(new SampleConfig("db1", 5432, Duration.ofSeconds(5)));

    List<SampleConfig> updates = new CopyOnWriteArrayList<>();
    Config.Subscription listenerSub = ref.onUpdate(updates::add);

    // Same effective values should not fire onUpdate
    config.update(Map.of("app.db.host", "db1", "app.db.port", "5432"));
    assertThat(updates).isEmpty();

    // Changed valid values update ref and notify listeners
    config.update(Map.of("app.db.host", "db2", "app.db.port", "5433"));
    assertThat(ref.get()).isEqualTo(new SampleConfig("db2", 5433, Duration.ofSeconds(5)));
    assertThat(updates).containsExactly(new SampleConfig("db2", 5433, Duration.ofSeconds(5)));

    // Invalid reload retains previous valid snapshot without notifying
    config.update(Map.of("app.db.host", "db3", "app.db.port", "not-a-number"));
    assertThat(ref.get()).isEqualTo(new SampleConfig("db2", 5433, Duration.ofSeconds(5)));
    assertThat(updates).hasSize(1);

    // Unsubscribing stops listener callbacks while ref continues updating
    listenerSub.close();
    config.update(Map.of("app.db.host", "db4", "app.db.port", "5434"));
    assertThat(ref.get()).isEqualTo(new SampleConfig("db4", 5434, Duration.ofSeconds(5)));
    assertThat(updates).hasSize(1);

    // Closing ConfigRef detaches underlying onChange subscription
    ref.close();
    config.update(Map.of("app.db.host", "db5", "app.db.port", "5435"));
    assertThat(ref.get()).isEqualTo(new SampleConfig("db4", 5434, Duration.ofSeconds(5)));
  }

  @Test
  void prefixedForwardsCustomListLookupAndOnChange() {
    ReloadableMapConfig base = new ReloadableMapConfig(Map.of("app.name", "one"));
    Config withCustomList =
        new Config() {
          @Override
          public Optional<String> getString(String key) {
            return base.getString(key);
          }

          @Override
          public Optional<List<String>> getList(String key) {
            return "app.tags".equals(key)
                ? Optional.of(List.of("yaml-a", "yaml-b"))
                : Optional.empty();
          }

          @Override
          public Subscription onChange(Consumer<Config> listener) {
            return base.onChange(listener);
          }
        };

    Config scoped = withCustomList.prefixed("app");
    assertThat(scoped.getList("tags")).hasValue(List.of("yaml-a", "yaml-b"));

    AtomicReference<String> observed = new AtomicReference<>();
    try (Config.Subscription _ =
        scoped.onChange(updated -> observed.set(updated.getString("name").orElse("")))) {
      base.update(Map.of("app.name", "two"));
      assertThat(observed.get()).isEqualTo("two");
    }
  }

  @Test
  void watchIsolatesThrowingListener() {
    ReloadableMapConfig config =
        new ReloadableMapConfig(Map.of("app.db.host", "db1", "app.db.port", "5432"));
    try (ConfigRef<SampleConfig> ref = config.watch("app.db", SampleConfig::read)) {
      List<SampleConfig> delivered = new ArrayList<>();
      ref.onUpdate(
          c -> {
            throw new IllegalStateException("listener boom");
          });
      ref.onUpdate(delivered::add);

      config.update(Map.of("app.db.host", "db2", "app.db.port", "5433"));
      assertThat(delivered).containsExactly(new SampleConfig("db2", 5433, Duration.ofSeconds(5)));
    }
  }
}
