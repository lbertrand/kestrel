package io.kestrel.testing;

import java.net.URI;
import java.net.http.HttpClient;

/** An HTTP client for making requests to a Kestrel application in a test. */
public class KestrelClient implements AutoCloseable {

  private final int port;
  private final String baseUri;
  private final HttpClient httpClient;

  public KestrelClient(int port) {
    this.port = port;
    this.baseUri = "http://localhost:" + port;
    this.httpClient = HttpClient.newHttpClient();
  }

  /** Returns the bound server port targeted by this client. */
  public int port() {
    return port;
  }

  /** Returns the base HTTP URI targeted by this client. */
  public URI baseUri() {
    return URI.create(baseUri);
  }

  /**
   * Begins building a GET request.
   *
   * @param path The request path.
   * @return A new client request builder.
   */
  public KestrelClientRequest get(String path) {
    return new KestrelClientRequest(httpClient, "GET", URI.create(baseUri + path));
  }

  /**
   * Begins building a PUT request.
   *
   * @param path The request path.
   * @return A new client request builder.
   */
  public KestrelClientRequest put(String path) {
    return new KestrelClientRequest(httpClient, "PUT", URI.create(baseUri + path));
  }

  /**
   * Begins building a DELETE request.
   *
   * @param path The request path.
   * @return A new client request builder.
   */
  public KestrelClientRequest delete(String path) {
    return new KestrelClientRequest(httpClient, "DELETE", URI.create(baseUri + path));
  }

  /**
   * Begins building a PATCH request.
   *
   * @param path The request path.
   * @return A new client request builder.
   */
  public KestrelClientRequest patch(String path) {
    return new KestrelClientRequest(httpClient, "PATCH", URI.create(baseUri + path));
  }

  /**
   * Begins building a POST request.
   *
   * @param path The request path.
   * @return A new client request builder.
   */
  public KestrelClientRequest post(String path) {
    return new KestrelClientRequest(httpClient, "POST", URI.create(baseUri + path));
  }

  /**
   * Begins building an OPTIONS request.
   *
   * @param path The request path.
   * @return A new client request builder.
   */
  public KestrelClientRequest options(String path) {
    return new KestrelClientRequest(httpClient, "OPTIONS", URI.create(baseUri + path));
  }

  @Override
  public void close() {
    httpClient.close();
  }
}
