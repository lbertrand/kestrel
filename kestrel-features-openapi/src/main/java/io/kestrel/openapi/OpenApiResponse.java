package io.kestrel.openapi;

import org.jspecify.annotations.Nullable;

/** OpenAPI response specification keyed by HTTP status code. */
public record OpenApiResponse(
    int statusCode,
    String description,
    @Nullable String contentType,
    @Nullable OpenApiSchema schema) {

  public OpenApiResponse {
    if (statusCode < 100 || statusCode > 599) {
      throw new IllegalArgumentException("Invalid HTTP status code: " + statusCode);
    }
    if (description == null || description.isBlank()) {
      throw new IllegalArgumentException("OpenAPI response description must not be null or blank");
    }
    description = description.trim();
    contentType = contentType == null || contentType.isBlank() ? null : contentType.trim();
  }
}
