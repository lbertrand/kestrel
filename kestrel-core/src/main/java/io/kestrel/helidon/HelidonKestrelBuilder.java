package io.kestrel.helidon;

import java.util.ArrayList;
import java.util.List;
import java.util.ServiceLoader;

import io.kestrel.Kestrel;
import io.kestrel.KestrelBuilder;
import io.kestrel.media.MediaSupport;

/**
 * Helidon-specific implementation of the KestrelBuilder. This builder is responsible for collecting
 * configuration and ultimately building a Helidon-backed Kestrel server.
 */
public class HelidonKestrelBuilder extends KestrelBuilder {

  @Override
  public Kestrel build() {
    List<MediaSupport> supports = new ArrayList<>(this.mediaSupports);
    if (supports.isEmpty()) {
      ServiceLoader.load(MediaSupport.class).forEach(supports::add);
    }

    return new HelidonKestrel(
        this.port,
        this.host,
        this.shutdownTimeout,
        List.copyOf(this.routeProviders),
        List.copyOf(this.filters),
        List.copyOf(this.components),
        List.copyOf(this.serverFeatures),
        List.copyOf(supports));
  }
}
