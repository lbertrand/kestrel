package io.kestrel.openapi;

import org.jspecify.annotations.Nullable;

/** OpenAPI security scheme definition under {@code components.securitySchemes}. */
public record OpenApiSecurityScheme(
    String type,
    @Nullable String scheme,
    @Nullable String bearerFormat,
    @Nullable String in,
    @Nullable String parameterName,
    @Nullable String description) {

  public OpenApiSecurityScheme {
    if (type == null || type.isBlank()) {
      throw new IllegalArgumentException("Security scheme type must not be null or blank");
    }
    type = type.trim();
    scheme = normalizeOptional(scheme);
    bearerFormat = normalizeOptional(bearerFormat);
    in = normalizeOptional(in);
    parameterName = normalizeOptional(parameterName);
    description = normalizeOptional(description);
  }

  /** Creates a standard HTTP Bearer JWT security scheme. */
  public static OpenApiSecurityScheme bearerJwt() {
    return new OpenApiSecurityScheme("http", "bearer", "JWT", null, null, null);
  }

  /** Creates an API key header security scheme. */
  public static OpenApiSecurityScheme apiKeyHeader(String headerName) {
    if (headerName == null || headerName.isBlank()) {
      throw new IllegalArgumentException("headerName must not be null or blank");
    }
    return new OpenApiSecurityScheme("apiKey", null, null, "header", headerName.trim(), null);
  }

  /** Creates an HTTP Basic authentication security scheme. */
  public static OpenApiSecurityScheme basicAuth() {
    return new OpenApiSecurityScheme("http", "basic", null, null, null, null);
  }

  private static @Nullable String normalizeOptional(@Nullable String value) {
    return value == null || value.isBlank() ? null : value.trim();
  }
}
