package io.kestrel.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import io.kestrel.Kestrel;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@org.jspecify.annotations.NullUnmarked
class DynamicConfigEdgeCasesTest {

  @Test
  void reloadsDirectoryAndDefaultPolledFile(@TempDir Path tempDir) throws Exception {
    Path dir = tempDir.resolve("dir");
    Files.createDirectories(dir);
    Path keyFile = dir.resolve("greeting");
    Files.writeString(keyFile, "v1", StandardCharsets.UTF_8);

    try (DynamicConfig dirCfg =
        DynamicConfig.builder().directory(dir).pollEvery(Duration.ofMillis(40)).build()) {
      assertThat(dirCfg.getString("greeting")).hasValue("v1");
      Files.writeString(keyFile, "v2", StandardCharsets.UTF_8);
      dirCfg.reload();
      assertThat(dirCfg.getString("greeting")).hasValue("v2");
    }

    Path yamlFile = tempDir.resolve("watched.yaml");
    Files.writeString(yamlFile, "polled:\n  val: one\n", StandardCharsets.UTF_8);
    try (DynamicConfig polledDefault =
        DynamicConfig.createDefault(
            key ->
                switch (key) {
                  case DynamicConfig.LOCATION_KEY -> yamlFile.toString();
                  case DynamicConfig.POLL_INTERVAL_KEY -> "40ms";
                  default -> null;
                },
            k -> null)) {
      assertThat(polledDefault.getString("polled.val")).hasValue("one");
      Files.writeString(yamlFile, "polled:\n  val: two\n", StandardCharsets.UTF_8);
      awaitCondition(() -> "two".equals(polledDefault.getString("polled.val").orElse("")));
    }
  }

  @Test
  void pollsOptionalUrlAndClosesSafely() throws Exception {
    AtomicReference<String> payload = new AtomicReference<>("remote:\n  val: init\n");
    Kestrel server =
        Kestrel.create()
            .port(0)
            .routes(
                r ->
                    r.get(
                        "/cfg.yaml",
                        (req, res) ->
                            res.header("Content-Type", "application/yaml").send(payload.get())))
            .start();

    try (DynamicConfig httpCfg =
        DynamicConfig.builder()
            .optionalUrl(URI.create("http://localhost:" + server.actualPort() + "/cfg.yaml"))
            .pollEvery(Duration.ofMillis(40))
            .build()) {
      assertThat(httpCfg.getString("remote.val")).hasValue("init");
      payload.set("remote:\n  val: updated\n");
      awaitCondition(() -> "updated".equals(httpCfg.getString("remote.val").orElse("")));
    } finally {
      server.stop();
    }
  }

  @Test
  void handlesShutdownHookErrorsIdempotentCloseAndListFallbacks() {
    io.helidon.config.Config helidonCfg =
        io.helidon.config.Config.just(
            io.helidon.config.ConfigSources.create(Map.of("scalar", "a,b")));
    AtomicInteger hookRuns = new AtomicInteger();
    AtomicInteger listenerRuns = new AtomicInteger();

    DynamicConfig cfg =
        new DynamicConfig(
            new DynamicConfig.DynamicConfigState(
                helidonCfg,
                () -> helidonCfg,
                null,
                null,
                List.of(
                    () -> {
                      throw new IllegalStateException("hook boom");
                    },
                    hookRuns::incrementAndGet)));
    cfg.onChange(c -> listenerRuns.incrementAndGet());

    assertThat(cfg.getList("missing")).isEmpty();
    assertThat(cfg.getList("scalar")).hasValue(List.of("a", "b"));

    assertThatCode(cfg::close).doesNotThrowAnyException();
    assertThat(hookRuns.get()).isEqualTo(1);
    cfg.close();
    assertThat(hookRuns.get()).isEqualTo(1);
    cfg.reload();
    assertThat(listenerRuns.get()).isZero();
  }

  @Test
  void configuresWatchInDefaultMode(@TempDir Path tempDir) throws Exception {
    Path watchedYaml = tempDir.resolve("watched-default.yaml");
    Files.writeString(watchedYaml, "watch:\n  val: first\n", StandardCharsets.UTF_8);

    try (DynamicConfig watchedDefault =
        DynamicConfig.createDefault(
            key -> DynamicConfig.LOCATION_KEY.equals(key) ? watchedYaml.toString() : null,
            k -> null)) {
      assertThat(watchedDefault.getString("watch.val")).hasValue("first");
    }
  }

  @Test
  void attachesWatchHooksAndDelegatesOptionalUrlMetadata(@TempDir Path tempDir) throws Exception {
    var plainState =
        DynamicConfig.builder()
            .optionalFile(tempDir.resolve("a.yaml"))
            .optionalDirectory(tempDir)
            .buildState();
    try (DynamicConfig ignored = new DynamicConfig(plainState)) {
      assertThat(plainState.hooks()).isEmpty();
    }

    var fileWatchState =
        DynamicConfig.builder().optionalFile(tempDir.resolve("a.yaml")).watchFiles().buildState();
    try (DynamicConfig ignored = new DynamicConfig(fileWatchState)) {
      assertThat(fileWatchState.hooks()).hasSize(2);
    }

    var dirWatchState =
        DynamicConfig.builder().optionalDirectory(tempDir).watchFiles().buildState();
    try (DynamicConfig ignored = new DynamicConfig(dirWatchState)) {
      assertThat(dirWatchState.hooks()).hasSize(2);
    }

    var delegate =
        io.helidon.config.ConfigSources.url(URI.create("http://127.0.0.1:1/missing.yaml").toURL())
            .mediaType(io.helidon.common.media.type.MediaTypes.APPLICATION_YAML)
            .parser(io.helidon.config.yaml.YamlConfigParser.create())
            .build();
    var wrapped = new DynamicConfigBuilder.OptionalUrlConfigSource(delegate);
    assertThat(wrapped.description()).isEqualTo(delegate.description()).isNotBlank();
    assertThat(wrapped.mediaType()).isPresent();
    assertThat(wrapped.parser()).isPresent();
    assertThat(wrapped.isModified(java.time.Instant.EPOCH))
        .isEqualTo(delegate.isModified(java.time.Instant.EPOCH));
  }

  private static void awaitCondition(java.util.function.BooleanSupplier condition)
      throws InterruptedException {
    awaitCondition(condition, Duration.ofSeconds(5));
  }

  private static void awaitCondition(java.util.function.BooleanSupplier condition, Duration timeout)
      throws InterruptedException {
    long deadline = System.nanoTime() + timeout.toNanos();
    while (System.nanoTime() < deadline) {
      if (condition.getAsBoolean()) {
        return;
      }
      TimeUnit.MILLISECONDS.sleep(20);
    }
    assertThat(condition.getAsBoolean()).isTrue();
  }
}
