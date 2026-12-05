package io.kestrel.messaging;

/**
 * Callback invoked for each consumed {@link Message} on a virtual thread with {@link
 * io.kestrel.TraceContext} bound via Java 25 {@link ScopedValue}.
 */
@FunctionalInterface
public interface MessageHandler {

  /** Processes a single consumed message. */
  void onMessage(Message message) throws Exception;
}
