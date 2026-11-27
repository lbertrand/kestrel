package io.kestrel.helidon;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;

import io.kestrel.Kestrel;
import io.kestrel.KestrelBuilder;

/**
 * Helidon-specific implementation of the KestrelBuilder. This builder is responsible for collecting
 * configuration and ultimately building a Helidon-backed Kestrel server.
 */
public class HelidonKestrelBuilder extends KestrelBuilder {

  @Override
  public Kestrel build() {
    return new HelidonKestrel(
        Optional.ofNullable(this.port),
        Optional.ofNullable(this.host),
        Optional.ofNullable(this.shutdownTimeout),
        List.copyOf(this.routeProviders),
        List.copyOf(this.filters),
        List.copyOf(this.components),
        List.copyOf(this.serverFeatures),
        List.copyOf(this.exceptionMappers),
        new LinkedHashMap<>(this.exceptionHandlers),
        Optional.ofNullable(this.config));
  }
}
