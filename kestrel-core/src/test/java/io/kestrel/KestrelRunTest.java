package io.kestrel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class KestrelRunTest {

  public static final class StubApplicationOne implements KestrelApplication {

    @Override
    public Kestrel createApp() {
      return new StubKestrel();
    }
  }

  public static final class StubApplicationTwo implements KestrelApplication {

    @Override
    public Kestrel createApp() {
      return new StubKestrel();
    }
  }

  private static final class StubKestrel implements Kestrel {

    private boolean started;

    @Override
    public void start() {
      this.started = true;
    }

    @Override
    public void start(int port) {
      this.started = true;
    }

    @Override
    public void stop() {}

    @Override
    public int actualPort() {
      return 0;
    }
  }

  @Test
  void runDiscoversSingleApplicationAndStarts(@TempDir Path tempDir) throws Exception {
    writeServicesFile(tempDir, StubApplicationOne.class.getName() + "\n");
    ClassLoader previous = Thread.currentThread().getContextClassLoader();
    try (var loader =
        new URLClassLoader(
            new URL[] {tempDir.toUri().toURL()}, KestrelRunTest.class.getClassLoader())) {
      Thread.currentThread().setContextClassLoader(loader);

      Kestrel app = Kestrel.run();
      assertThat(app).isInstanceOf(StubKestrel.class);
      assertThat(((StubKestrel) app).started).isTrue();

      Kestrel appWithArgs = Kestrel.run(new String[] {"--env=test"});
      assertThat(appWithArgs).isInstanceOf(StubKestrel.class);
      assertThat(((StubKestrel) appWithArgs).started).isTrue();
    } finally {
      Thread.currentThread().setContextClassLoader(previous);
    }
  }

  @Test
  void runThrowsWhenNoApplicationFound() throws Exception {
    ClassLoader previous = Thread.currentThread().getContextClassLoader();
    try (var emptyLoader = new URLClassLoader(new URL[0], null)) {
      Thread.currentThread().setContextClassLoader(emptyLoader);

      assertThatThrownBy(Kestrel::run)
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("No KestrelApplication implementation found");
    } finally {
      Thread.currentThread().setContextClassLoader(previous);
    }
  }

  @Test
  void runThrowsWhenMultipleApplicationsFound(@TempDir Path tempDir) throws Exception {
    writeServicesFile(
        tempDir, StubApplicationOne.class.getName() + "\n" + StubApplicationTwo.class.getName());
    ClassLoader previous = Thread.currentThread().getContextClassLoader();
    try (var loader =
        new URLClassLoader(
            new URL[] {tempDir.toUri().toURL()}, KestrelRunTest.class.getClassLoader())) {
      Thread.currentThread().setContextClassLoader(loader);

      assertThatThrownBy(() -> Kestrel.run(new String[0]))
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
