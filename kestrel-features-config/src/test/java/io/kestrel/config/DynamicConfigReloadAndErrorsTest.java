package io.kestrel.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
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
}
