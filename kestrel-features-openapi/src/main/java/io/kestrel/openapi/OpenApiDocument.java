package io.kestrel.openapi;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import io.kestrel.HttpMethod;

/** Immutable OpenAPI 3.1 document model with built-in JSON and YAML rendering. */
public final class OpenApiDocument {

  /** Fixed OpenAPI specification version emitted by Kestrel. */
  public static final String OPENAPI_VERSION = "3.1.0";

  private final OpenApiInfo info;
  private final List<OpenApiServer> servers;
  private final List<OpenApiOperation> operations;
  private final Map<String, OpenApiSchema> schemas;
  private final Map<String, OpenApiSecurityScheme> securitySchemes;

  private OpenApiDocument(Builder builder) {
    this.info = builder.info;
    this.servers = List.copyOf(builder.servers);
    this.operations = List.copyOf(builder.operations);
    this.schemas = Collections.unmodifiableMap(new LinkedHashMap<>(builder.schemas));
    this.securitySchemes =
        Collections.unmodifiableMap(new LinkedHashMap<>(builder.securitySchemes));
  }

  /** Creates a new {@link Builder} with required API title and version. */
  public static Builder builder(String title, String version) {
    return new Builder(OpenApiInfo.of(title, version));
  }

  /** Creates a new {@link Builder} initialized with the provided {@link OpenApiInfo}. */
  public static Builder builder(OpenApiInfo info) {
    return new Builder(Objects.requireNonNull(info, "info must not be null"));
  }

  public OpenApiInfo info() {
    return info;
  }

  public List<OpenApiServer> servers() {
    return servers;
  }

  public List<OpenApiOperation> operations() {
    return operations;
  }

  public Map<String, OpenApiSchema> schemas() {
    return schemas;
  }

  public Map<String, OpenApiSecurityScheme> securitySchemes() {
    return securitySchemes;
  }

  /** Renders this document as deterministic RFC 8259 OpenAPI 3.1 JSON. */
  public String toJson() {
    return OpenApiJsonRenderer.render(this);
  }

  /** Renders this document as deterministic YAML 1.2 OpenAPI 3.1 specification text. */
  public String toYaml() {
    return OpenApiYamlRenderer.render(this);
  }

  /** Mutable builder producing an immutable {@link OpenApiDocument}. */
  public static final class Builder {

    private record OperationKey(HttpMethod method, String path) {}

    private OpenApiInfo info;
    private final List<OpenApiServer> servers = new ArrayList<>();
    private final List<OpenApiOperation> operations = new ArrayList<>();
    private final Set<OperationKey> seenOperations = new HashSet<>();
    private final Map<String, OpenApiSchema> schemas = new LinkedHashMap<>();
    private final Map<String, OpenApiSecurityScheme> securitySchemes = new LinkedHashMap<>();

    private Builder(OpenApiInfo info) {
      this.info = info;
    }

    public Builder info(OpenApiInfo info) {
      this.info = Objects.requireNonNull(info, "info must not be null");
      return this;
    }

    public Builder addServer(OpenApiServer server) {
      this.servers.add(Objects.requireNonNull(server, "server must not be null"));
      return this;
    }

    public Builder addOperation(OpenApiOperation operation) {
      Objects.requireNonNull(operation, "operation must not be null");
      OperationKey key = new OperationKey(operation.method(), operation.path());
      if (!seenOperations.add(key)) {
        throw new IllegalArgumentException(
            "Duplicate OpenAPI operation: " + operation.method() + " " + operation.path());
      }
      this.operations.add(operation);
      return this;
    }

    public Builder addSchema(String name, OpenApiSchema schema) {
      if (name == null || name.isBlank()) {
        throw new IllegalArgumentException("schema name must not be null or blank");
      }
      this.schemas.put(name.trim(), Objects.requireNonNull(schema, "schema must not be null"));
      return this;
    }

    public Builder addSecurityScheme(String name, OpenApiSecurityScheme scheme) {
      if (name == null || name.isBlank()) {
        throw new IllegalArgumentException("security scheme name must not be null or blank");
      }
      this.securitySchemes.put(
          name.trim(), Objects.requireNonNull(scheme, "scheme must not be null"));
      return this;
    }

    public OpenApiDocument build() {
      return new OpenApiDocument(this);
    }
  }
}
