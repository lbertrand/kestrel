package io.kestrel.messaging;

/** Unchecked exception thrown when message publishing, consumption, or serialization fails. */
public final class MessagingException extends RuntimeException {

  public MessagingException(String message) {
    super(message);
  }

  public MessagingException(String message, Throwable cause) {
    super(message, cause);
  }
}
