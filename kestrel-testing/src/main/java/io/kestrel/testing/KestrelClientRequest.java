package io.kestrel.testing;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import io.kestrel.media.MediaWriter;

import org.jspecify.annotations.Nullable;

/** Represents a client request that is ready to be sent. */
public class KestrelClientRequest {

  private final HttpClient httpClient;
  private final String method;
  private final URI baseUri;
  private final Map<String, List<String>> queryParams = new LinkedHashMap<>();
  private final Map<String, String> headers = new LinkedHashMap<>();
  private HttpRequest.BodyPublisher bodyPublisher = HttpRequest.BodyPublishers.noBody();
  private @Nullable String contentType;

  public KestrelClientRequest(HttpClient httpClient, String method, URI uri) {
    this.httpClient = httpClient;
    this.method = method;
    this.baseUri = uri;
  }

  public String httpMethod() {
    return method;
  }

  public URI uri() {
    return buildUri();
  }

  /**
   * Adds a query parameter to the request.
   *
   * @param name The name of the parameter.
   * @param value The value of the parameter.
   * @return This builder instance for chaining.
   */
  public KestrelClientRequest queryParam(String name, Object value) {
    this.queryParams.computeIfAbsent(name, k -> new ArrayList<>()).add(String.valueOf(value));
    return this;
  }

  /**
   * Adds a header to the request.
   *
   * @param name The name of the header.
   * @param value The value of the header.
   * @return This builder instance for chaining.
   */
  public KestrelClientRequest header(String name, String value) {
    this.headers.put(name, value);
    return this;
  }

  /**
   * Sets the {@code Authorization: Bearer <token>} request header.
   *
   * @param token Non-blank bearer token.
   * @return This builder instance for chaining.
   */
  public KestrelClientRequest bearerToken(String token) {
    Objects.requireNonNull(token, "token must not be null");
    if (token.isBlank()) {
      throw new IllegalArgumentException("token must not be blank");
    }
    return header("Authorization", "Bearer " + token);
  }

  /**
   * Sets the request body as a raw string.
   *
   * @param body The body of the request as a String.
   * @return This builder instance for chaining.
   */
  public KestrelClientRequest body(String body) {
    this.bodyPublisher = HttpRequest.BodyPublishers.ofString(body);
    return this;
  }

  /**
   * Sets the request body by serializing a value using an explicit zero-reflection {@link
   * MediaWriter}. Sets {@code Content-Type} from {@link MediaWriter#contentType()} when present.
   *
   * @param value The body value to serialize.
   * @param writer The writer used to serialize the body.
   * @param <T> The body type.
   * @return This builder instance for chaining.
   */
  public <T> KestrelClientRequest body(T value, MediaWriter<T> writer) {
    Objects.requireNonNull(writer, "writer must not be null");
    var out = new ByteArrayOutputStream();
    writer.write(value, out);
    this.bodyPublisher = HttpRequest.BodyPublishers.ofByteArray(out.toByteArray());
    String writerContentType = writer.contentType();
    if (writerContentType != null && !writerContentType.isBlank()) {
      this.contentType = writerContentType;
    }
    return this;
  }

  /**
   * Sets the Content-Type header for the request.
   *
   * @param contentType The content type string.
   * @return This builder instance for chaining.
   */
  public KestrelClientRequest contentType(String contentType) {
    this.contentType = contentType;
    return this;
  }

  /**
   * Sends the HTTP request.
   *
   * @return The response from the server.
   */
  public KestrelClientResponse exchange() {
    try {
      var requestBuilder = HttpRequest.newBuilder().uri(buildUri()).method(method, bodyPublisher);

      if (contentType != null) {
        requestBuilder.header("Content-Type", contentType);
      }

      // Default to JSON acceptance for our tests
      requestBuilder.header("Accept", "application/json, */*");

      // Add custom headers
      headers.forEach(requestBuilder::header);

      var request = requestBuilder.build();

      var response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
      return new KestrelClientResponse(response);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new KestrelClientConnectionException("HTTP request interrupted: " + e.getMessage(), e);
    } catch (IOException e) {
      throw new KestrelClientConnectionException(
          "Error sending HTTP request: " + e.getMessage(), e);
    }
  }

  private URI buildUri() {
    if (queryParams.isEmpty()) {
      return baseUri;
    }

    String query =
        queryParams.entrySet().stream()
            .flatMap(
                e ->
                    e.getValue().stream()
                        .map(
                            v ->
                                URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8)
                                    + "="
                                    + URLEncoder.encode(v, StandardCharsets.UTF_8)))
            .collect(Collectors.joining("&"));

    String currentUri = baseUri.toString();
    String separator = currentUri.contains("?") ? "&" : "?";
    return URI.create(currentUri + separator + query);
  }
}
