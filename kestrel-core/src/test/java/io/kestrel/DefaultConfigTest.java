package io.kestrel;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@org.jspecify.annotations.NullUnmarked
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

                @Override
                public int read(byte[] b, int off, int len) throws IOException {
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

  @Test
  void enforcesFourTierPrecedenceAndHyphenEnvNormalization(@TempDir Path tempDir) throws Exception {
    Files.writeString(
        tempDir.resolve("application.properties"),
        "app.only-base=base\napp.profiled=base\napp.env-only=base\napp.sys-prop=base\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        tempDir.resolve("application-dev.properties"),
        "app.profiled=dev\napp.multi=dev\napp.env-only=dev\napp.sys-prop=dev\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        tempDir.resolve("application-local.properties"),
        "app.multi=local\n",
        StandardCharsets.UTF_8);

    Map<String, String> sysProps =
        Map.of(Defaults.PROFILE_KEY, "dev, , local", "app.sys-prop", "fromSys");
    Map<String, String> envVars = Map.of("APP_ENV_ONLY", "fromEnv", "APP_SYS_PROP", "fromEnv");

    try (var loader = new URLClassLoader(new URL[] {tempDir.toUri().toURL()}, null)) {
      DefaultConfig config = new DefaultConfig(sysProps::get, envVars::get, loader);
      assertThat(config.getString("app.only-base")).hasValue("base");
      assertThat(config.getString("app.profiled")).hasValue("dev");
      assertThat(config.getString("app.multi")).hasValue("local");
      assertThat(config.getString("app.env-only")).hasValue("fromEnv");
      assertThat(config.getString("app.sys-prop")).hasValue("fromSys");
    }
  }

  @Test
  void resolvesActiveProfileFromEnvOrBasePropertiesAndIgnoresMissingProfile(@TempDir Path tempDir)
      throws Exception {
    Files.writeString(
        tempDir.resolve("application.properties"),
        "kestrel.profile=baseprof\napp.key=base\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        tempDir.resolve("application-baseprof.properties"),
        "app.key=fromBaseProfile\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        tempDir.resolve("application-envprof.properties"),
        "app.key=fromEnvProfile\n",
        StandardCharsets.UTF_8);

    try (var loader = new URLClassLoader(new URL[] {tempDir.toUri().toURL()}, null)) {
      var fromBase = new DefaultConfig(k -> null, k -> null, loader);
      assertThat(fromBase.getString("app.key")).hasValue("fromBaseProfile");

      var fromEnv =
          new DefaultConfig(k -> null, Map.of("KESTREL_PROFILE", "envprof,missing")::get, loader);
      assertThat(fromEnv.getString("app.key")).hasValue("fromEnvProfile");

      var nullLoader = new DefaultConfig(k -> null, k -> null, null);
      assertThat(nullLoader.getString("app.key")).isEmpty();
    }
  }
}
