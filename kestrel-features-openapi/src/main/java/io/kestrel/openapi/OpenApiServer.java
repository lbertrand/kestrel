package io.kestrel.openapi;

import org.jspecify.annotations.Nullable;

/** OpenAPI {@code server} entry describing a base URL and optional description. */
public record OpenApiServer(String url, @Nullable String description) {

  public OpenApiServer {
    if (url == null || url.isBlank()) {
      throw new IllegalArgumentException("OpenAPI server URL must not be null or blank");
    }
    url = url.trim();
    description = description == null || description.isBlank() ? null : description.trim();
  }

  /** Creates an {@link OpenApiServer} with the given URL. */
  public static OpenApiServer of(String url) {
    return new OpenApiServer(url, null);
  }
}
