package io.kestrel.openapi;

import org.jspecify.annotations.Nullable;

/** OpenAPI {@code info} metadata describing the API title, version, and optional documentation. */
public record OpenApiInfo(
    String title, String version, @Nullable String description, @Nullable String termsOfService) {

  public OpenApiInfo {
    if (title == null || title.isBlank()) {
      throw new IllegalArgumentException("OpenAPI info title must not be null or blank");
    }
    if (version == null || version.isBlank()) {
      throw new IllegalArgumentException("OpenAPI info version must not be null or blank");
    }
    title = title.trim();
    version = version.trim();
    description = normalizeOptional(description);
    termsOfService = normalizeOptional(termsOfService);
  }

  /** Creates an {@link OpenApiInfo} with the given non-blank title and version. */
  public static OpenApiInfo of(String title, String version) {
    return new OpenApiInfo(title, version, null, null);
  }

  /** Returns a copy with the specified description. */
  public OpenApiInfo withDescription(@Nullable String description) {
    return new OpenApiInfo(title, version, description, termsOfService);
  }

  /** Returns a copy with the specified terms-of-service URL. */
  public OpenApiInfo withTermsOfService(@Nullable String termsOfService) {
    return new OpenApiInfo(title, version, description, termsOfService);
  }

  private static @Nullable String normalizeOptional(@Nullable String value) {
    return value == null || value.isBlank() ? null : value.trim();
  }
}
