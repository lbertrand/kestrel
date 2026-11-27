package io.kestrel.openapi;

import java.util.Objects;

import org.jspecify.annotations.Nullable;

/** OpenAPI request body specification for an operation. */
public record OpenApiRequestBody(
    String contentType, OpenApiSchema schema, boolean required, @Nullable String description) {

  public OpenApiRequestBody {
    if (contentType == null || contentType.isBlank()) {
      throw new IllegalArgumentException("contentType must not be null or blank");
    }
    Objects.requireNonNull(schema, "schema must not be null");
    contentType = contentType.trim();
    description = description == null || description.isBlank() ? null : description.trim();
  }
}
