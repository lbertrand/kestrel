package io.kestrel.outbox;

/**
 * Callback invoked by {@link OutboxRelay} to deliver each claimed {@link OutboxEvent} to an
 * external broker, webhook, or downstream handler.
 */
@FunctionalInterface
public interface OutboxDispatcher {

  /**
   * Dispatches a single claimed outbox event.
   *
   * @param event Claimed outbox event.
   * @throws Exception if delivery fails and should be retried with backoff.
   */
  void dispatch(OutboxEvent event) throws Exception;
}
