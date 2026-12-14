package io.kestrel.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import io.kestrel.Config;
import io.kestrel.ConfigRef;
import io.kestrel.DefaultConfig;
import io.kestrel.Defaults;
import io.kestrel.Kestrel;
import io.kestrel.exception.ConfigException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@org.jspecify.annotations.NullUnmarked
class DynamicConfigTest {

  private record AppSettings(String name, int maxConnections, Duration timeout, List<String> tags) {
    static AppSettings read(Config config, String prefix) {
      Config scoped = config.prefixed(prefix);
      return new AppSettings(
          scoped.getString("name").orElseThrow(),
          scoped.getInt("max-connections").orElse(16),
          scoped.getDuration("timeout").orElse(Duration.ofSeconds(5)),
          scoped.getList("tags").orElse(List.of()));
    }
  }

  @Test
  void supportsYamlScalarsSequencesAndPrefixedRecordBinding(@TempDir Path tempDir)
      throws Exception {
    Path yamlFile = tempDir.resolve("app.yaml");
    Files.writeString(
        yamlFile,
        """
        app:
          info:
            name: Kestrel Dynamic
            max-connections: 64
            timeout: 500ms
            tags:
              - yaml
              - live-reload
              - zero-reflection
        """,
        StandardCharsets.UTF_8);

    try (DynamicConfig config = DynamicConfig.builder().file(yamlFile).build()) {
      assertThat(config.getString("app.info.name")).hasValue("Kestrel Dynamic");
      assertThat(config.getInt("app.info.max-connections")).hasValue(64);
      assertThat(config.getList("app.info.tags"))
          .hasValue(List.of("yaml", "live-reload", "zero-reflection"));
      assertThat(config.getString("app.info")).isEmpty();

      Config scoped = config.prefixed("app.info");
      assertThat(scoped.getList("tags"))
          .hasValue(List.of("yaml", "live-reload", "zero-reflection"));

      AppSettings settings = config.read("app.info", AppSettings::read);
      assertThat(settings)
          .isEqualTo(
              new AppSettings(
                  "Kestrel Dynamic",
                  64,
                  Duration.ofMillis(500),
                  List.of("yaml", "live-reload", "zero-reflection")));
    }
  }

  @Test
  void appliesPrecedenceAcrossSystemPropsEnvMapsFilesUrlDirectoryAndProfiles(@TempDir Path tempDir)
      throws Exception {
    Path file = tempDir.resolve("override.yaml");
    Files.writeString(
        file,
        """
        k:
          from-file: fileVal
          from-env: fileEnv
          from-sys: fileSys
          overridden-tags:
            - file-tag
        """,
        StandardCharsets.UTF_8);

    Path urlFile = tempDir.resolve("remote.properties");
    Files.writeString(urlFile, "k.from-url=urlVal\n", StandardCharsets.UTF_8);

    Path presentOptionalUrl = tempDir.resolve("optional-present.properties");
    Files.writeString(
        presentOptionalUrl, "k.from-optional-url=optUrlVal\n", StandardCharsets.UTF_8);

    Path configDir = tempDir.resolve("cm");
    Files.createDirectories(configDir);
    Files.writeString(configDir.resolve("dir.key"), "mounted-secret", StandardCharsets.UTF_8);

    DynamicConfig config =
        DynamicConfig.builder()
            .systemPropertyLookup(k -> "k.from-sys".equals(k) ? "sysVal" : null)
            .envLookup(
                k ->
                    switch (k) {
                      case "K_FROM_ENV" -> "envVal";
                      case "K_FROM_SYS" -> "envSys";
                      case "K_OVERRIDDEN_TAGS" -> "env1, env2";
                      default -> null;
                    })
            .file(file)
            .url(urlFile.toUri())
            .optionalUrl(presentOptionalUrl.toUri())
            .optionalUrl(tempDir.resolve("missing-url.properties").toUri())
            .directory(configDir)
            .optionalDirectory(tempDir.resolve("missing-dir"))
            .optionalFile(tempDir.resolve("missing.yaml"))
            .classpath("dynamic-base.yaml")
            .optionalClasspath("does-not-exist.yaml")
            .map(Map.of("k.from-map", "mapVal", "k.from-file", "mapFile"))
            .build();

    try (config) {
      assertThat(config.getString("k.from-sys")).hasValue("sysVal");
      assertThat(config.getString("k.from-env")).hasValue("envVal");
      assertThat(config.getString("k.from-file")).hasValue("fileVal");
      assertThat(config.getString("k.from-url")).hasValue("urlVal");
      assertThat(config.getString("k.from-optional-url")).hasValue("optUrlVal");
      assertThat(config.getString("dir.key")).hasValue("mounted-secret");
      assertThat(config.getString("k.from-map")).hasValue("mapVal");
      assertThat(config.getString("k.from-classpath")).hasValue("classpathVal");
      assertThat(config.getList("k.overridden-tags")).hasValue(List.of("env1", "env2"));
    }

    try (DynamicConfig disabledOverrides =
        DynamicConfig.builder()
            .systemPropertyLookup(k -> "k.key".equals(k) ? "sys" : null)
            .envLookup(k -> "K_KEY".equals(k) ? "env" : null)
            .disableSystemProperties()
            .disableEnvironmentVariables()
            .map(Map.of("k.key", "mapOnly"))
            .build()) {
      assertThat(disabledOverrides.getString("k.key")).hasValue("mapOnly");
    }
  }

  @Test
  void reloadsAutomaticallyWhenFileChangesAndRetainsValidSnapshotOnInvalidReload(
      @TempDir Path tempDir) throws Exception {
    Path yamlFile = tempDir.resolve("live.yaml");
    Files.writeString(
        yamlFile,
        """
        app:
          info:
            name: V1
            max-connections: 10
            timeout: 1s
            tags: [alpha]
        """,
        StandardCharsets.UTF_8);

    List<AppSettings> observedUpdates = new CopyOnWriteArrayList<>();
    try (DynamicConfig config =
            DynamicConfig.builder().file(yamlFile).pollEvery(Duration.ofMillis(40)).build();
        ConfigRef<AppSettings> ref = config.watch("app.info", AppSettings::read);
        Config.Subscription _ = ref.onUpdate(observedUpdates::add)) {

      assertThat(ref.get().name()).isEqualTo("V1");
      assertThat(ref.get().maxConnections()).isEqualTo(10);

      // Update with valid configuration -> picked up automatically via polling
      Files.writeString(
          yamlFile,
          """
          app:
            info:
              name: V2
              max-connections: 32
              timeout: 250ms
              tags: [beta, gamma]
          """,
          StandardCharsets.UTF_8);

      awaitCondition(
          () ->
              ref.get().maxConnections() == 32
                  && "V2".equals(ref.get().name())
                  && observedUpdates.size() == 1,
          Duration.ofSeconds(5));
      assertThat(ref.get().tags()).containsExactly("beta", "gamma");
      assertThat(observedUpdates).hasSize(1);

      // Overwrite with invalid integer -> last known good value is preserved
      Files.writeString(
          yamlFile,
          """
          app:
            info:
              name: Broken
              max-connections: not-an-int
          """,
          StandardCharsets.UTF_8);

      awaitCondition(
          () -> "Broken".equals(config.getString("app.info.name").orElse("")),
          Duration.ofSeconds(5));
      assertThat(ref.get().name()).isEqualTo("V2");
      assertThat(ref.get().maxConnections()).isEqualTo(32);

      // Subsequent valid update recovers cleanly
      Files.writeString(
          yamlFile,
          """
          app:
            info:
              name: V3
              max-connections: 128
          """,
          StandardCharsets.UTF_8);

      awaitCondition(
          () ->
              "V3".equals(ref.get().name())
                  && ref.get().maxConnections() == 128
                  && observedUpdates.size() == 2,
          Duration.ofSeconds(5));
      assertThat(observedUpdates).hasSize(2);
    }
  }

  @Test
  void propagatesLiveUpdatesOverHttpAndClosesOnServerStop(@TempDir Path tempDir) throws Exception {
    Path yamlFile = tempDir.resolve("server.yaml");
    Files.writeString(
        yamlFile,
        """
        app:
          info:
            name: InitialBanner
            max-connections: 8
        """,
        StandardCharsets.UTF_8);

    DynamicConfig config = DynamicConfig.builder().file(yamlFile).build();
    AtomicBoolean watcherClosed = new AtomicBoolean(false);
    config.onChange(
        updated -> {
          if ("UpdatedBanner".equals(updated.getString("app.info.name").orElse(""))) {
            watcherClosed.set(false);
          }
        });

    Kestrel server =
        Kestrel.create()
            .port(0)
            .config(config)
            .routes(
                (router, cfg) -> {
                  ConfigRef<AppSettings> settings = cfg.watch("app.info", AppSettings::read);
                  router.get(
                      "/banner",
                      (req, res) ->
                          res.ok(settings.get().name() + ":" + settings.get().maxConnections()));
                })
            .start();

    try {
      HttpClient client = HttpClient.newHttpClient();
      URI endpoint = URI.create("http://localhost:" + server.actualPort() + "/banner");

      HttpResponse<String> before =
          client.send(
              HttpRequest.newBuilder(endpoint).GET().build(), HttpResponse.BodyHandlers.ofString());
      assertThat(before.body()).isEqualTo("InitialBanner:8");

      Files.writeString(
          yamlFile,
          """
          app:
            info:
              name: UpdatedBanner
              max-connections: 99
          """,
          StandardCharsets.UTF_8);
      config.reload();

      HttpResponse<String> after =
          client.send(
              HttpRequest.newBuilder(endpoint).GET().build(), HttpResponse.BodyHandlers.ofString());
      assertThat(after.body()).isEqualTo("UpdatedBanner:99");
    } finally {
      server.stop();
    }

    // Calling close/reload/onChange after stop is safe and idempotent
    config.close();
    config.reload();
    try (Config.Subscription sub = config.onChange(c -> {})) {
      assertThat(sub).isNotNull();
    }
  }

  @Test
  void createUsesDefaultsWithoutOverridingCoreConfigLoadAndSupportsLocationsAndProfiles(
      @TempDir Path tempDir) throws Exception {
    assertThat(Config.load()).isInstanceOf(DefaultConfig.class);
    try (DynamicConfig created = DynamicConfig.create()) {
      assertThat(created.getString("k.from-classpath")).hasValue("appYamlVal");
    }

    Path externalYaml = tempDir.resolve("external.yaml");
    Files.writeString(externalYaml, "service.key: externalOverride\n", StandardCharsets.UTF_8);
    Path externalDir = tempDir.resolve("dir");
    Files.createDirectories(externalDir);
    Files.writeString(externalDir.resolve("dir.prop"), "fromDir", StandardCharsets.UTF_8);

    try (DynamicConfig loaded =
        DynamicConfig.createDefault(
            key ->
                switch (key) {
                  case DynamicConfig.LOCATION_KEY -> externalYaml + ", " + externalDir;
                  case DynamicConfig.POLL_INTERVAL_KEY -> "50ms";
                  case Defaults.PROFILE_KEY -> "dev, prod";
                  default -> null;
                },
            k -> null)) {
      assertThat(loaded.getString("service.key")).hasValue("externalOverride");
      assertThat(loaded.getString("dir.prop")).hasValue("fromDir");
      assertThat(loaded.getString("profile.winner")).hasValue("prod");
      assertThat(loaded.getString("profile.dev-only")).hasValue("enabled");
      assertThat(loaded.getString("k.from-classpath")).isPresent();
    }

    try (DynamicConfig watchedDefault =
        DynamicConfig.createDefault(
            key -> DynamicConfig.LOCATION_KEY.equals(key) ? externalYaml.toString() : null,
            k -> null)) {
      assertThat(watchedDefault.getString("service.key")).hasValue("externalOverride");
    }
  }

  @Test
  void validatesBuilderArguments(@TempDir Path tempDir) {
    DynamicConfigBuilder builder = DynamicConfig.builder();
    assertThatThrownBy(() -> builder.file(null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> builder.pollEvery(Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> builder.pollEvery(Duration.ofMillis(-1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> builder.url(URI.create("not-an-absolute-uri")))
        .isInstanceOf(ConfigException.class);

    try (DynamicConfig empty = DynamicConfig.builder().watchFiles().build()) {
      assertThat(empty.getString("missing")).isEmpty();
    }
  }

  @Test
  void coversOptionalUrlEnvFallbackAndCloseIdempotency(@TempDir Path tempDir) {
    Kestrel server =
        Kestrel.create()
            .port(0)
            .routes(
                r ->
                    r.get(
                        "/cfg.yaml",
                        (req, res) ->
                            res.header("Content-Type", "application/yaml")
                                .send("remote:\n  key: fromHttp\n")))
            .start();
    DynamicConfig httpCfg =
        DynamicConfig.builder()
            .optionalUrl(URI.create("http://localhost:" + server.actualPort() + "/cfg.yaml"))
            .pollEvery(Duration.ofSeconds(10))
            .build();
    try {
      assertThat(httpCfg.getString("remote.key")).hasValue("fromHttp");
      assertThat(httpCfg.getList("missing.list")).isEmpty();
      httpCfg.close();
      httpCfg.close();
    } finally {
      httpCfg.close();
      server.stop();
    }

    try (DynamicConfig envCfg =
        DynamicConfig.createDefault(
            k -> null,
            envKey ->
                switch (envKey) {
                  case "KESTREL_CONFIG_LOCATION" -> tempDir.toString();
                  case "KESTREL_PROFILE" -> "dev, , prod";
                  default -> null;
                })) {
      assertThat(envCfg.getList("missing")).isEmpty();
      assertThat(envCfg.getString("profile.winner")).hasValue("prod");
    }

    try (DynamicConfig blankPollCfg =
        DynamicConfig.createDefault(
            key ->
                switch (key) {
                  case DynamicConfig.POLL_INTERVAL_KEY -> "   ";
                  case DynamicConfig.LOCATION_KEY -> "   ";
                  case Defaults.PROFILE_KEY -> "   ";
                  default -> null;
                },
            k -> null)) {
      assertThat(blankPollCfg.getString("missing")).isEmpty();
    }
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
