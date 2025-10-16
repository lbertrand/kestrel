package io.kestrel.testing;

/**
 * An exception thrown by the KestrelClient when there is an error sending the HTTP request or
 * receiving a response due to I/O or interruption.
 */
public class KestrelClientConnectionException extends RuntimeException {

  public KestrelClientConnectionException(String message, Throwable cause) {
    super(message, cause);
  }
}
