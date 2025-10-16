package io.kestrel.testing;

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
import java.util.stream.Collectors;

import io.kestrel.media.MediaContext;

import jakarta.json.bind.Jsonb;
import jakarta.json.bind.JsonbBuilder;

/** Represents a client request that is ready to be sent. */
public class KestrelClientRequest {

  private final HttpClient httpClient;
  private final String method;
  private final URI baseUri;
  private final MediaContext mediaContext;
  private final Map<String, List<String>> queryParams = new LinkedHashMap<>();
  private final Map<String, String> headers = new LinkedHashMap<>();
  private HttpRequest.BodyPublisher bodyPublisher = HttpRequest.BodyPublishers.noBody();
  private String contentType;

  public KestrelClientRequest(
      HttpClient httpClient, String method, URI uri, MediaContext mediaContext) {
    this.httpClient = httpClient;
    this.method = method;
    this.baseUri = uri;
    this.mediaContext = mediaContext;
  }

  public String httpMethod() {
    return method;
  }

  public URI uri() {
    return buildUri();
  }

  public MediaContext mediaContext() {
    return mediaContext;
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
   * Sets the request body by serializing a Plain Old Java Object (POJO) to JSON. This method also
   * sets the `Content-Type` header to `application/json`.
   *
   * @param pojo The POJO to serialize and send.
   * @return This builder instance for chaining.
   */
  public KestrelClientRequest body(Object pojo) {
    Jsonb jsonb = JsonbBuilder.create();
    this.bodyPublisher = HttpRequest.BodyPublishers.ofString(jsonb.toJson(pojo));
    this.contentType = "application/json";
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
      return new KestrelClientResponse(response, mediaContext);
    } catch (IOException | InterruptedException e) {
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
