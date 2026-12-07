package io.kestrel.openapi;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import io.kestrel.HttpMethod;

import org.jspecify.annotations.Nullable;

/** Immutable OpenAPI operation definition bound to an HTTP method and normalized path. */
public final class OpenApiOperation {

  private final HttpMethod method;
  private final String path;
  private final @Nullable String operationId;
  private final @Nullable String summary;
  private final @Nullable String description;
  private final List<String> tags;
  private final List<OpenApiParameter> parameters;
  private final @Nullable OpenApiRequestBody requestBody;
  private final List<OpenApiResponse> responses;
  private final List<String> securitySchemes;
  private final boolean deprecated;

  private OpenApiOperation(Builder builder) {
    this.method = builder.method;
    this.path = builder.path;
    this.operationId = builder.operationId;
    this.summary = builder.summary;
    this.description = builder.description;
    this.tags = List.copyOf(builder.tags);
    this.parameters = List.copyOf(builder.parameters);
    this.requestBody = builder.requestBody;
    this.responses = List.copyOf(builder.responses);
    this.securitySchemes = List.copyOf(builder.securitySchemes);
    this.deprecated = builder.deprecated;
  }

  /** Creates a builder for an operation targeting {@code method} and {@code path}. */
  public static Builder builder(HttpMethod method, String path) {
    return new Builder(method, path);
  }

  public HttpMethod method() {
    return method;
  }

  public String path() {
    return path;
  }

  public @Nullable String operationId() {
    return operationId;
  }

  public @Nullable String summary() {
    return summary;
  }

  public @Nullable String description() {
    return description;
  }

  public List<String> tags() {
    return tags;
  }

  public List<OpenApiParameter> parameters() {
    return parameters;
  }

  public @Nullable OpenApiRequestBody requestBody() {
    return requestBody;
  }

  public List<OpenApiResponse> responses() {
    return responses;
  }

  public List<String> securitySchemes() {
    return securitySchemes;
  }

  public boolean deprecated() {
    return deprecated;
  }

  /** Mutable builder producing an immutable {@link OpenApiOperation}. */
  public static final class Builder {

    private final HttpMethod method;
    private final String path;
    private @Nullable String operationId;
    private @Nullable String summary;
    private @Nullable String description;
    private final Set<String> tags = new LinkedHashSet<>();
    private final List<OpenApiParameter> parameters = new ArrayList<>();
    private @Nullable OpenApiRequestBody requestBody;
    private final List<OpenApiResponse> responses = new ArrayList<>();
    private final Set<Integer> seenStatusCodes = new HashSet<>();
    private final Set<String> securitySchemes = new LinkedHashSet<>();
    private boolean deprecated;

    private Builder(HttpMethod method, String path) {
      this.method = Objects.requireNonNull(method, "method must not be null");
      if (path == null || path.isBlank() || !path.startsWith("/")) {
        throw new IllegalArgumentException("Operation path must start with '/': " + path);
      }
      this.path = path.trim();
    }

    public Builder operationId(@Nullable String operationId) {
      this.operationId = normalizeOptional(operationId);
      return this;
    }

    public Builder summary(@Nullable String summary) {
      this.summary = normalizeOptional(summary);
      return this;
    }

    public Builder description(@Nullable String description) {
      this.description = normalizeOptional(description);
      return this;
    }

    public Builder addTag(String tag) {
      if (tag == null || tag.isBlank()) {
        throw new IllegalArgumentException("tag must not be null or blank");
      }
      this.tags.add(tag.trim());
      return this;
    }

    public Builder addParameter(OpenApiParameter parameter) {
      this.parameters.add(Objects.requireNonNull(parameter, "parameter must not be null"));
      return this;
    }

    public Builder requestBody(@Nullable OpenApiRequestBody requestBody) {
      this.requestBody = requestBody;
      return this;
    }

    public Builder addResponse(OpenApiResponse response) {
      Objects.requireNonNull(response, "response must not be null");
      if (!seenStatusCodes.add(response.statusCode())) {
        throw new IllegalArgumentException(
            "Duplicate OpenAPI response statusCode: " + response.statusCode());
      }
      this.responses.add(response);
      return this;
    }

    public Builder addSecurityScheme(String schemeName) {
      if (schemeName == null || schemeName.isBlank()) {
        throw new IllegalArgumentException("schemeName must not be null or blank");
      }
      this.securitySchemes.add(schemeName.trim());
      return this;
    }

    public Builder deprecated(boolean deprecated) {
      this.deprecated = deprecated;
      return this;
    }

    public OpenApiOperation build() {
      return new OpenApiOperation(this);
    }

    private static @Nullable String normalizeOptional(@Nullable String value) {
      return value == null || value.isBlank() ? null : value.trim();
    }
  }
}
