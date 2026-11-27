package io.kestrel.staticfiles;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import io.kestrel.helidon.HelidonServerFeature;

import io.helidon.webserver.staticcontent.ClasspathHandlerConfig;
import io.helidon.webserver.staticcontent.StaticContentFeature;

/** Provides static file serving capabilities for Kestrel applications. */
public record StaticFiles(List<StaticMapping> mappings) implements HelidonServerFeature {

  /** Validates and defensively copies the static mappings list. */
  public StaticFiles {
    mappings = List.copyOf(Objects.requireNonNull(mappings, "mappings must not be null"));
  }

  /** Represents a mapping between a classpath location and a web context. */
  public record StaticMapping(String location, String context) {

    /** Validates non-null location and context. */
    public StaticMapping {
      Objects.requireNonNull(location, "location must not be null");
      Objects.requireNonNull(context, "context must not be null");
    }
  }

  /**
   * Creates a feature that serves static files from a classpath directory.
   *
   * @param classpathPath The path on the classpath to serve files from (e.g., "static").
   * @return A new {@link StaticFiles} feature.
   */
  public static StaticFiles fromClasspath(String classpathPath) {
    return new StaticFiles(List.of(new StaticMapping(classpathPath, "/")));
  }

  /**
   * Configures the web context path for the last added mapping.
   *
   * @param webContext The web prefix (e.g., "/static").
   * @return A new {@link StaticFiles} feature with the updated context for the last mapping.
   */
  public StaticFiles at(String webContext) {
    if (mappings.isEmpty()) {
      return this;
    }
    List<StaticMapping> newMappings = new ArrayList<>(mappings);
    StaticMapping last = newMappings.remove(newMappings.size() - 1);
    newMappings.add(new StaticMapping(last.location(), webContext));
    return new StaticFiles(List.copyOf(newMappings));
  }

  /**
   * Adds another classpath location to be served.
   *
   * @param classpathPath The classpath path.
   * @return A new {@link StaticFiles} feature with the added mapping.
   */
  public StaticFiles and(String classpathPath) {
    List<StaticMapping> newMappings = new ArrayList<>(mappings);
    newMappings.add(new StaticMapping(classpathPath, "/"));
    return new StaticFiles(List.copyOf(newMappings));
  }

  @Override
  public io.helidon.webserver.spi.ServerFeature helidonFeature() {
    var builder = StaticContentFeature.builder();
    for (StaticMapping mapping : mappings) {
      builder.addClasspath(
          ClasspathHandlerConfig.builder()
              .location(mapping.location())
              .context(mapping.context())
              .build());
    }
    return builder.build();
  }
}
