package io.kestrel.openapi;

import java.util.Objects;

import org.jspecify.annotations.Nullable;

/** OpenAPI parameter definition for path, query, header, or cookie parameters. */
public record OpenApiParameter(
    String name,
    ParameterIn in,
    boolean required,
    OpenApiSchema schema,
    @Nullable String description) {

  /** Supported parameter locations in OpenAPI 3.1. */
  public enum ParameterIn {
    PATH("path"),
    QUERY("query"),
    HEADER("header"),
    COOKIE("cookie");

    private final String wireName;

    ParameterIn(String wireName) {
      this.wireName = wireName;
    }

    /** Returns the lowercase OpenAPI {@code in} wire value. */
    public String wireName() {
      return wireName;
    }
  }

  public OpenApiParameter {
    if (name == null || name.isBlank()) {
      throw new IllegalArgumentException("OpenAPI parameter name must not be null or blank");
    }
    Objects.requireNonNull(in, "in must not be null");
    Objects.requireNonNull(schema, "schema must not be null");
    name = name.trim();
    description = description == null || description.isBlank() ? null : description.trim();
  }
}
