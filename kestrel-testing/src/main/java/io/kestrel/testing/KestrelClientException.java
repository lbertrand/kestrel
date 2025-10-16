package io.kestrel.testing;

/**
 * An exception thrown by the KestrelClient when an HTTP response is received with a non-2xx status
 * code.
 */
public class KestrelClientException extends RuntimeException {

  private final KestrelClientResponse response;

  public KestrelClientException(String message, KestrelClientResponse response) {
    super(message);
    this.response = response;
  }

  /**
   * Gets the response that caused this exception.
   *
   * @return The client response.
   */
  public KestrelClientResponse getResponse() {
    return response;
  }
}
