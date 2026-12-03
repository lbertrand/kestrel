package io.kestrel.exception;

/**
 * Unchecked exception thrown when an incoming request payload or multipart upload exceeds its
 * configured byte or part count limit (mapped to HTTP {@code 413 Payload Too Large}).
 */
public class PayloadTooLargeException extends RuntimeException {

  private final long maxBytes;

  /**
   * Creates a {@link PayloadTooLargeException} with the given message.
   *
   * @param message Failure description.
   */
  public PayloadTooLargeException(String message) {
    this(message, -1L);
  }

  /**
   * Creates a {@link PayloadTooLargeException} with the given message and configured limit.
   *
   * @param message Failure description.
   * @param maxBytes Configured maximum byte limit, or {@code -1} if part-count limit triggered.
   */
  public PayloadTooLargeException(String message, long maxBytes) {
    super(message);
    this.maxBytes = maxBytes;
  }

  /**
   * Returns the configured byte limit that was exceeded, or {@code -1} if not byte-based.
   *
   * @return Maximum byte limit or {@code -1}.
   */
  public long maxBytes() {
    return maxBytes;
  }
}
