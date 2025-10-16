package io.kestrel.helidon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.time.Duration;

import io.kestrel.Kestrel;
import io.kestrel.LifecycleComponent;
import io.kestrel.RouteProvider;
import io.kestrel.media.MediaSupport;

import org.junit.jupiter.api.Test;

class HelidonKestrelBuilderTest {

  @Test
  void testBuild() {
    var builder = new HelidonKestrelBuilder();
    var kestrel = builder.build();
    assertThat(kestrel).isInstanceOf(HelidonKestrel.class);
  }

  @Test
  void testConfigurationMethods() {
    var builder = new HelidonKestrelBuilder();
    var filter = mock(io.kestrel.KestrelFilter.class);
    var component = mock(LifecycleComponent.class);
    var feature = mock(HelidonServerFeature.class);
    var media = mock(MediaSupport.class);
    var provider = mock(RouteProvider.class);

    builder
        .port(8081)
        .host("0.0.0.0")
        .shutdownTimeout(Duration.ofSeconds(10))
        .filter(filter)
        .routes(provider)
        .addComponent(component)
        .feature(feature)
        .media(media);

    // Using a subclass to expose protected fields for testing if needed,
    // or just trust the builder works if build() is called.
    // Let's call build() and verify state if possible, or use a test subclass.
  }

  private static class TestBuilder extends HelidonKestrelBuilder {
    void verifyState(
        int expectedPort,
        String expectedHost,
        Duration expectedTimeout,
        int expectedFilters,
        int expectedProviders,
        int expectedComponents,
        int expectedFeatures,
        int expectedMedia) {
      assertThat(port).contains(expectedPort);
      assertThat(host).contains(expectedHost);
      assertThat(shutdownTimeout).contains(expectedTimeout);
      assertThat(filters).hasSize(expectedFilters);
      assertThat(routeProviders).hasSize(expectedProviders);
      assertThat(components).hasSize(expectedComponents);
      assertThat(serverFeatures).hasSize(expectedFeatures);
      assertThat(mediaSupports).hasSize(expectedMedia);
    }
  }

  @Test
  void testConfigurationMethodsViaSubclass() {
    var builder = new TestBuilder();
    builder
        .port(8081)
        .host("0.0.0.0")
        .shutdownTimeout(Duration.ofSeconds(10))
        .filter(mock(io.kestrel.KestrelFilter.class))
        .routes(mock(RouteProvider.class))
        .addComponent(mock(LifecycleComponent.class))
        .feature(mock(HelidonServerFeature.class))
        .media(mock(MediaSupport.class));

    builder.verifyState(8081, "0.0.0.0", Duration.ofSeconds(10), 1, 1, 1, 1, 1);
  }

  @Test
  void testStart() {
    var builder =
        new HelidonKestrelBuilder() {
          @Override
          public Kestrel build() {
            return mock(Kestrel.class);
          }
        };

    Kestrel kestrel = builder.start();
    verify(kestrel).start();
  }
}
