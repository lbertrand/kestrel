package io.kestrel.media.json;

import io.kestrel.helidon.HelidonMediaSupportAdapter;

import io.helidon.common.Weighted;
import io.helidon.common.config.Config;
import io.helidon.http.media.spi.MediaSupportProvider;

/** Helidon SPI provider for Kestrel's reflection-based JSON media support. */
public class JsonMediaSupportProvider implements MediaSupportProvider, Weighted {
  @Override
  public String configKey() {
    return "json-reflection";
  }

  @Override
  public double weight() {
    // High weight to ensure this provider is selected over Helidon's default JSON-B support
    return 100.0;
  }

  @Override
  public io.helidon.http.media.MediaSupport create(Config config, String name) {
    return new HelidonMediaSupportAdapter(new JsonMediaSupport());
  }
}
