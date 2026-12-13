package io.kestrel.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import io.kestrel.exception.ConfigException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@org.jspecify.annotations.NullUnmarked
class DynamicConfigReloadAndErrorsTest {

  @Test
  void wrapsHelidonConfigExceptionAndSuppressesNoOpReloadNotifications(@TempDir Path tempDir)
      throws Exception {
    Path missing = tempDir.resolve("missing.properties");
    assertThatThrownBy(() -> DynamicConfig.builder().file(missing).build())
        .isInstanceOf(ConfigException.class);

    Path configFile = tempDir.resolve("app.properties");
    Files.writeString(configFile, "feature.flag=one\n");

    try (DynamicConfig cfg = DynamicConfig.builder().file(configFile).build()) {
      AtomicInteger changes = new AtomicInteger();
      cfg.onChange(updated -> changes.incrementAndGet());

      // Reload with identical content must NOT fire onChange
      cfg.reload();
      assertThat(changes.get()).isZero();

      // Reload with actual value change MUST fire onChange
      Files.writeString(configFile, "feature.flag=two\n");
      cfg.reload();
      assertThat(changes.get()).isEqualTo(1);
      assertThat(cfg.getString("feature.flag")).contains("two");
    }
  }

  @Test
  void rollsBackHooksOnBuildFailureAndHandlesOptionalUrlAndPolling(@TempDir Path tempDir)
      throws Exception {
    Path watchDir = Files.createDirectory(tempDir.resolve("cfgdir"));
    Files.writeString(watchDir.resolve("k1"), "v1");
    Path missing = tempDir.resolve("missing.properties");
    assertThatThrownBy(
            () -> DynamicConfig.builder().directory(watchDir).watchFiles().file(missing).build())
        .isInstanceOf(ConfigException.class);

    Path f1 = tempDir.resolve("f1.properties");
    Files.writeString(f1, "a=1\n");
    try (DynamicConfig cfg =
        DynamicConfig.builder()
            .disableSystemProperties()
            .disableEnvironmentVariables()
            .file(f1)
            .optionalUrl(java.net.URI.create("http://127.0.0.1:1/absent.properties"))
            .pollEvery(java.time.Duration.ofMillis(25))
            .build()) {
      var configThreads =
          Thread.getAllStackTraces().keySet().stream()
              .filter(th -> th.getName().startsWith("kestrel-config-") && th.isAlive())
              .toList();
      assertThat(configThreads).isNotEmpty().allMatch(Thread::isDaemon);
      assertThat(cfg.getString("a")).contains("1");
      cfg.reload();
      // Second reload from a different thread verifies reload() releases its lock
      Thread t = Thread.ofVirtual().start(cfg::reload);
      t.join(2_000);
      assertThat(t.isAlive()).isFalse();
      assertThat(cfg.getString("a")).contains("1");
    }

    DynamicConfig closedCfg = DynamicConfig.builder().file(f1).build();
    AtomicInteger postClose = new AtomicInteger();
    closedCfg.onChange(c -> postClose.incrementAndGet());
    closedCfg.close();
    Files.writeString(f1, "a=2\n");
    closedCfg.reload();
    assertThat(postClose.get()).isZero();

    Map<String, String> sysProps =
        Map.of(
            "kestrel.config.location",
            f1.toString(),
            "kestrel.config.profiles",
            " ,dev",
            "kestrel.config.poll-interval",
            "PT0.05S");
    try (DynamicConfig loaded =
        DynamicConfig.createDefault(
            sysProps::get, k -> "KESTREL_CONFIG_PROFILES".equals(k) ? "prod" : null)) {
      assertThat(loaded.getString("a")).contains("2");
    }

    try (DynamicConfig envLocationCfg =
        DynamicConfig.createDefault(
            k -> null, k -> "KESTREL_CONFIG_LOCATION".equals(k) ? f1.toString() : null)) {
      assertThat(envLocationCfg.getString("a")).contains("2");
    }

    var bodyRef = new java.util.concurrent.atomic.AtomicReference<>("k=v1\n");
    var server =
        com.sun.net.httpserver.HttpServer.create(
            new java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/cfg.properties",
        ex -> {
          byte[] bytes = bodyRef.get().getBytes(java.nio.charset.StandardCharsets.UTF_8);
          ex.sendResponseHeaders(200, bytes.length);
          try (var os = ex.getResponseBody()) {
            os.write(bytes);
          }
        });
    server.start();
    try (DynamicConfig urlCfg =
        DynamicConfig.builder()
            .disableSystemProperties()
            .disableEnvironmentVariables()
            .optionalUrl(
                java.net.URI.create(
                    "http://127.0.0.1:" + server.getAddress().getPort() + "/cfg.properties"))
            .pollEvery(java.time.Duration.ofMillis(25))
            .build()) {
      assertThat(urlCfg.getString("k")).contains("v1");
      bodyRef.set("k=v2\n");
      urlCfg.reload();
      assertThat(urlCfg.getString("k")).contains("v2");
    } finally {
      server.stop(0);
    }

    long threadsBefore =
        Thread.getAllStackTraces().keySet().stream()
            .filter(th -> th.getName().startsWith("kestrel-config-") && th.isAlive())
            .count();
    assertThatThrownBy(
            () ->
                DynamicConfig.builder()
                    .file(f1)
                    .pollEvery(java.time.Duration.ofMillis(25))
                    .file(tempDir.resolve("missing.properties"))
                    .build())
        .isInstanceOf(ConfigException.class);
    long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(2);
    long threadsAfter = Long.MAX_VALUE;
    while (System.nanoTime() < deadline) {
      threadsAfter =
          Thread.getAllStackTraces().keySet().stream()
              .filter(th -> th.getName().startsWith("kestrel-config-") && th.isAlive())
              .count();
      if (threadsAfter <= threadsBefore) {
        break;
      }
      Thread.sleep(10);
    }
    assertThat(threadsAfter).isLessThanOrEqualTo(threadsBefore);
  }

  @Test
  void runsShutdownHooksInReverseOrderAndPollsDirectorySource(@TempDir Path dir) throws Exception {
    Path dirEntry = dir.resolve("dir.key");
    Files.writeString(dirEntry, "one");
    try (DynamicConfig dirCfg =
        DynamicConfig.builder()
            .disableSystemProperties()
            .disableEnvironmentVariables()
            .directory(dir)
            .pollEvery(java.time.Duration.ofMillis(25))
            .build()) {
      assertThat(dirCfg.getString("dir.key")).contains("one");
      Files.writeString(dirEntry, "two");
      dirCfg.reload();
      assertThat(dirCfg.getString("dir.key")).contains("two");
    }

    Path propFile = dir.resolve("watch.properties");
    Files.writeString(propFile, "dir.key=two\n");

    var hookOrder = new java.util.ArrayList<Integer>();
    io.helidon.config.Config emptyHelidon = io.helidon.config.Config.empty();
    var backingHooks = java.util.List.<Runnable>of(() -> hookOrder.add(1), () -> hookOrder.add(2));
    var checkedHooks =
        new java.util.AbstractList<Runnable>() {
          @Override
          public Runnable get(int index) {
            if (index < 0 || index >= backingHooks.size()) {
              throw new AssertionError("Out-of-bounds hook index: " + index);
            }
            return backingHooks.get(index);
          }

          @Override
          public int size() {
            return backingHooks.size();
          }
        };
    DynamicConfig hookCfg =
        new DynamicConfig(
            new DynamicConfig.DynamicConfigState(
                emptyHelidon, () -> emptyHelidon, null, null, checkedHooks));
    hookCfg.close();
    assertThat(hookOrder).containsExactly(2, 1);

    DynamicConfig weakCfg = DynamicConfig.builder().file(propFile).build();
    var weakListener = registerTempListener(weakCfg);
    weakCfg.close();
    for (int i = 0; i < 25 && weakListener.get() != null; i++) {
      System.gc();
      Thread.sleep(10);
    }
    assertThat(weakListener.get()).isNull();
    assertThat(weakCfg.getString("dir.key")).contains("two");

    try (DynamicConfig watchCfg =
        DynamicConfig.createDefault(
            k -> "kestrel.config.location".equals(k) ? propFile.toString() : null, k -> null)) {
      assertThat(watchCfg.getString("dir.key")).contains("two");
    }

    try (DynamicConfig profileCfg =
        DynamicConfig.createDefault(
            k -> io.kestrel.Defaults.PROFILE_KEY.equals(k) ? "dev, ,prod" : null, k -> null)) {
      assertThat(profileCfg.getString("profile.dev-only")).contains("enabled");
      assertThat(profileCfg.getString("profile.winner")).contains("prod");
    }
  }

  private static java.lang.ref.WeakReference<java.util.function.Consumer<io.kestrel.Config>>
      registerTempListener(DynamicConfig cfg) {
    var marker = new int[1];
    java.util.function.Consumer<io.kestrel.Config> listener = c -> marker[0]++;
    cfg.onChange(listener);
    return new java.lang.ref.WeakReference<>(listener);
  }
}
