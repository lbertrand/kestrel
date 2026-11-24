package io.kestrel.aot.testing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import io.kestrel.Kestrel;
import io.kestrel.KestrelApplication;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@org.jspecify.annotations.NullUnmarked
class AotAppProviderTest {

  private static final Kestrel STUB_KESTREL =
      new Kestrel() {
        @Override
        public void start() {}

        @Override
        public void start(int port) {}

        @Override
        public void stop() {}

        @Override
        public int actualPort() {
          return 0;
        }
      };

  public static final class StubAppOne implements KestrelApplication {

    @Override
    public Kestrel createApp() {
      return STUB_KESTREL;
    }
  }

  public static final class StubAppTwo implements KestrelApplication {

    @Override
    public Kestrel createApp() {
      return STUB_KESTREL;
    }
  }

  @Test
  void createApp_shouldDiscoverAndApplyRouteProviders() {
    AotAppProvider aotAppProvider = new AotAppProvider();

    Kestrel app = aotAppProvider.createApp();

    assertThat(app).isNotNull();
    assertThat(aotAppProvider.createApp(null, null)).isNotNull();
    assertThat(aotAppProvider.createApp(Set.of(AotAppProviderTest.class), Map.of())).isNotNull();
    assertThat(aotAppProvider.createApp(Set.of(DummyRouteProvider.class), Map.of())).isNotNull();
  }

  @Test
  void createApp_shouldDelegateToSingleDiscoveredKestrelApplication(@TempDir Path tempDir)
      throws Exception {
    writeServicesFile(tempDir, StubAppOne.class.getName() + "\n");
    ClassLoader previous = Thread.currentThread().getContextClassLoader();
    try (var loader =
        new URLClassLoader(
            new URL[] {tempDir.toUri().toURL()}, AotAppProviderTest.class.getClassLoader())) {
      Thread.currentThread().setContextClassLoader(loader);

      Kestrel app = new AotAppProvider().createApp();
      assertThat(app).isSameAs(STUB_KESTREL);
      assertThat(new AotAppProvider().createApp(Set.of(String.class), Map.of()))
          .isSameAs(STUB_KESTREL);
      assertThat(new AotAppProvider().createApp(Set.of(), Map.of(String.class, "override")))
          .isSameAs(STUB_KESTREL);
    } finally {
      Thread.currentThread().setContextClassLoader(previous);
    }
  }

  @Test
  void createApp_shouldThrowWhenMultipleKestrelApplicationsExist(@TempDir Path tempDir)
      throws Exception {
    writeServicesFile(tempDir, StubAppOne.class.getName() + "\n" + StubAppTwo.class.getName());
    ClassLoader previous = Thread.currentThread().getContextClassLoader();
    try (var loader =
        new URLClassLoader(
            new URL[] {tempDir.toUri().toURL()}, AotAppProviderTest.class.getClassLoader())) {
      Thread.currentThread().setContextClassLoader(loader);

      assertThatThrownBy(() -> new AotAppProvider().createApp())
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("Multiple KestrelApplication implementations found");
    } finally {
      Thread.currentThread().setContextClassLoader(previous);
    }
  }

  private void writeServicesFile(Path root, String content) throws Exception {
    Path serviceFile = root.resolve("META-INF/services/io.kestrel.KestrelApplication");
    Files.createDirectories(serviceFile.getParent());
    Files.writeString(serviceFile, content, StandardCharsets.UTF_8);
  }
}
