package io.kestrel.testing;

import java.net.URI;
import java.net.http.HttpClient;

import io.kestrel.media.MediaContext;

/** An HTTP client for making requests to a Kestrel application in a test. */
public class KestrelClient {

  private final String baseUri;
  private final HttpClient httpClient;
  private final MediaContext mediaContext;

  public KestrelClient(int port, MediaContext mediaContext) {
    this.baseUri = "http://localhost:" + port;
    this.httpClient = HttpClient.newHttpClient();
    this.mediaContext = mediaContext;
  }

  /**
   * Begins building a GET request.
   *
   * @param path The request path.
   * @return A new client request builder.
   */
  public KestrelClientRequest get(String path) {
    return new KestrelClientRequest(httpClient, "GET", URI.create(baseUri + path), mediaContext);
  }

  /**
   * Begins building a PUT request.
   *
   * @param path The request path.
   * @return A new client request builder.
   */
  public KestrelClientRequest put(String path) {
    return new KestrelClientRequest(httpClient, "PUT", URI.create(baseUri + path), mediaContext);
  }

  /**
   * Begins building a DELETE request.
   *
   * @param path The request path.
   * @return A new client request builder.
   */
  public KestrelClientRequest delete(String path) {
    return new KestrelClientRequest(httpClient, "DELETE", URI.create(baseUri + path), mediaContext);
  }

  /**
   * Begins building a PATCH request.
   *
   * @param path The request path.
   * @return A new client request builder.
   */
  public KestrelClientRequest patch(String path) {
    return new KestrelClientRequest(httpClient, "PATCH", URI.create(baseUri + path), mediaContext);
  }

  /**
   * Begins building a POST request.
   *
   * @param path The request path.
   * @return A new client request builder.
   */
  public KestrelClientRequest post(String path) {
    return new KestrelClientRequest(httpClient, "POST", URI.create(baseUri + path), mediaContext);
  }
}
