package io.kestrel.aot.media.json;

import io.kestrel.helidon.HelidonMediaSupportAdapter;

import io.helidon.common.config.Config;
import io.helidon.http.media.MediaSupport;
import io.helidon.http.media.spi.MediaSupportProvider;

/** Helidon SPI provider for Kestrel's AOT JSON media support. */
public class AotJsonMediaSupportProvider implements MediaSupportProvider {
  @Override
  public String configKey() {
    return "json-aot";
  }

  @Override
  public MediaSupport create(Config config, String name) {
    return new HelidonMediaSupportAdapter(new AotJsonMediaSupport());
  }
}
