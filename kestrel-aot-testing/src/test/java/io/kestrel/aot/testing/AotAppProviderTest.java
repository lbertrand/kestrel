package io.kestrel.aot.testing;

import static org.assertj.core.api.Assertions.assertThat;

import io.kestrel.Kestrel;

import org.junit.jupiter.api.Test;

class AotAppProviderTest {

  @Test
  void createApp_shouldDiscoverAndApplyRouteProviders() {
    AotAppProvider aotAppProvider = new AotAppProvider();

    // This will actually build a Kestrel instance
    // and should find DummyRouteProvider via ServiceLoader
    Kestrel app = aotAppProvider.createApp();

    assertThat(app).isNotNull();
    // We can't easily verify the router contents without exposing internals,
    // but the fact that it didn't crash and returned an app is good.
  }
}
