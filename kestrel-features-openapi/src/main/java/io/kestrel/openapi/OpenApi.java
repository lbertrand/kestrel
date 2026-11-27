package io.kestrel.openapi;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

import io.kestrel.RouteProvider;
import io.kestrel.Router;
import io.kestrel.media.MediaWriter;

/**
 * Immutable OpenAPI 3.1 {@link RouteProvider} serving pre-rendered JSON, YAML, and optional UI
 * documentation endpoints with zero runtime reflection or per-request serialization.
 */
public final class OpenApi implements RouteProvider {

  private static final MediaWriter<byte[]> JSON_BYTES_WRITER =
      new RawBytesWriter("application/json; charset=utf-8");
  private static final MediaWriter<byte[]> YAML_BYTES_WRITER =
      new RawBytesWriter("application/yaml; charset=utf-8");
  private static final MediaWriter<byte[]> HTML_BYTES_WRITER =
      new RawBytesWriter("text/html; charset=utf-8");

  private final String title;
  private final byte[] jsonBytes;
  private final byte[] yamlBytes;
  private final String jsonPath;
  private final String yamlPath;
  private final OpenApiUi ui;
  private final String uiPath;

  private OpenApi(
      String title,
      byte[] jsonBytes,
      byte[] yamlBytes,
      String jsonPath,
      String yamlPath,
      OpenApiUi ui,
      String uiPath) {
    this.title = title;
    this.jsonBytes = jsonBytes;
    this.yamlBytes = yamlBytes;
    this.jsonPath = jsonPath;
    this.yamlPath = yamlPath;
    this.ui = ui;
    this.uiPath = uiPath;
  }

  /**
   * Creates an {@link OpenApi} route provider by pre-rendering {@code document} once to UTF-8 JSON
   * and YAML byte payloads.
   */
  public static OpenApi of(OpenApiDocument document) {
    Objects.requireNonNull(document, "document must not be null");
    return fromPreRendered(document.info().title(), document.toJson(), document.toYaml());
  }

  /** Creates an {@link OpenApi} route provider from pre-rendered JSON and YAML strings. */
  public static OpenApi fromPreRendered(String title, String json, String yaml) {
    if (title == null || title.isBlank()) {
      throw new IllegalArgumentException("title must not be null or blank");
    }
    if (json == null || json.isBlank()) {
      throw new IllegalArgumentException("json must not be null or blank");
    }
    if (yaml == null || yaml.isBlank()) {
      throw new IllegalArgumentException("yaml must not be null or blank");
    }
    return new OpenApi(
        title.trim(),
        json.getBytes(StandardCharsets.UTF_8),
        yaml.getBytes(StandardCharsets.UTF_8),
        "/openapi.json",
        "/openapi.yaml",
        OpenApiUi.NONE,
        "/openapi");
  }

  /**
   * Loads pre-rendered JSON and YAML OpenAPI documents generated at build time from the classpath.
   */
  public static OpenApi fromClasspath(
      String jsonResourcePath, String yamlResourcePath, String title) {
    if (title == null || title.isBlank()) {
      throw new IllegalArgumentException("title must not be null or blank");
    }
    byte[] json = readClasspathBytes(jsonResourcePath);
    byte[] yaml = readClasspathBytes(yamlResourcePath);
    return new OpenApi(
        title.trim(), json, yaml, "/openapi.json", "/openapi.yaml", OpenApiUi.NONE, "/openapi");
  }

  /** Returns the configured JSON specification route path. */
  public String jsonPath() {
    return jsonPath;
  }

  /** Returns a copy serving the JSON specification at {@code jsonPath}. */
  public OpenApi jsonPath(String jsonPath) {
    String normalized = validateRoutePath("jsonPath", jsonPath);
    validateDistinctPaths(normalized, yamlPath, ui, uiPath);
    return new OpenApi(title, jsonBytes, yamlBytes, normalized, yamlPath, ui, uiPath);
  }

  /** Returns the configured YAML specification route path. */
  public String yamlPath() {
    return yamlPath;
  }

  /** Returns a copy serving the YAML specification at {@code yamlPath}. */
  public OpenApi yamlPath(String yamlPath) {
    String normalized = validateRoutePath("yamlPath", yamlPath);
    validateDistinctPaths(jsonPath, normalized, ui, uiPath);
    return new OpenApi(title, jsonBytes, yamlBytes, jsonPath, normalized, ui, uiPath);
  }

  /** Returns the configured interactive documentation UI mode. */
  public OpenApiUi ui() {
    return ui;
  }

  /** Returns a copy with the specified interactive documentation {@link OpenApiUi} mode. */
  public OpenApi ui(OpenApiUi ui) {
    Objects.requireNonNull(ui, "ui must not be null");
    validateDistinctPaths(jsonPath, yamlPath, ui, uiPath);
    return new OpenApi(title, jsonBytes, yamlBytes, jsonPath, yamlPath, ui, uiPath);
  }

  /** Returns the configured interactive HTML UI route path. */
  public String uiPath() {
    return uiPath;
  }

  /** Returns a copy serving the HTML documentation UI at {@code uiPath}. */
  public OpenApi uiPath(String uiPath) {
    String normalized = validateRoutePath("uiPath", uiPath);
    validateDistinctPaths(jsonPath, yamlPath, ui, normalized);
    return new OpenApi(title, jsonBytes, yamlBytes, jsonPath, yamlPath, ui, normalized);
  }

  @Override
  public void configure(Router router) {
    router.get(jsonPath, (req, res) -> res.ok(jsonBytes, JSON_BYTES_WRITER));
    router.get(yamlPath, (req, res) -> res.ok(yamlBytes, YAML_BYTES_WRITER));
    if (ui != OpenApiUi.NONE) {
      byte[] htmlBytes = ui.renderHtml(title, jsonPath).getBytes(StandardCharsets.UTF_8);
      router.get(
          uiPath,
          (req, res) ->
              res.header("X-Content-Type-Options", "nosniff").ok(htmlBytes, HTML_BYTES_WRITER));
    }
  }

  private static byte[] readClasspathBytes(String resourcePath) {
    if (resourcePath == null || resourcePath.isBlank()) {
      throw new IllegalArgumentException("resourcePath must not be null or blank");
    }
    String normalized =
        resourcePath.startsWith("/") ? resourcePath.substring(1) : resourcePath.trim();
    ClassLoader loader = OpenApi.class.getClassLoader();
    try (InputStream in = loader.getResourceAsStream(normalized)) {
      if (in == null) {
        throw new IllegalStateException("OpenAPI classpath resource not found: " + normalized);
      }
      return in.readAllBytes();
    } catch (IOException e) {
      throw new UncheckedIOException("Failed to read OpenAPI resource: " + normalized, e);
    }
  }

  private static String validateRoutePath(String field, String path) {
    if (path == null || path.isBlank() || !path.startsWith("/")) {
      throw new IllegalArgumentException(field + " must start with '/': " + path);
    }
    return path.trim();
  }

  private static void validateDistinctPaths(
      String jsonPath, String yamlPath, OpenApiUi ui, String uiPath) {
    if (jsonPath.equals(yamlPath)) {
      throw new IllegalArgumentException("jsonPath and yamlPath must be distinct: " + jsonPath);
    }
    if (ui != OpenApiUi.NONE && (uiPath.equals(jsonPath) || uiPath.equals(yamlPath))) {
      throw new IllegalArgumentException(
          "uiPath must be distinct from jsonPath and yamlPath: " + uiPath);
    }
  }

  private record RawBytesWriter(String contentType) implements MediaWriter<byte[]> {
    @Override
    public void write(byte[] value, OutputStream out) {
      try {
        out.write(value);
      } catch (IOException e) {
        throw new UncheckedIOException("Failed to write OpenAPI payload", e);
      }
    }
  }
}
