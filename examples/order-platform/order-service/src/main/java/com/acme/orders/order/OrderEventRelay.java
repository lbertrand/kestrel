package com.acme.orders.order;

import java.util.concurrent.atomic.AtomicInteger;

import io.kestrel.aot.annotations.Singleton;
import io.kestrel.aot.locks.DistributedLock;
import io.kestrel.aot.outbox.OutboxHandler;
import io.kestrel.aot.scheduling.Scheduled;
import io.kestrel.media.json.JsonCodec;
import io.kestrel.messaging.MessagePublisher;

@Singleton
public class OrderEventRelay {

  private static final JsonCodec<OrderCreatedEvent> EVENT_CODEC =
      JsonCodec.of(OrderCreatedEvent.class);

  private final MessagePublisher publisher;
  private final AtomicInteger reconcileTicks = new AtomicInteger();

  public OrderEventRelay(MessagePublisher publisher) {
    this.publisher = publisher;
  }

  @OutboxHandler(eventType = "order.created")
  public void onOrderCreated(OrderCreatedEvent event) {
    publisher.publishJson("orders.events", String.valueOf(event.orderId()), event, EVENT_CODEC);
  }

  @Scheduled(every = "PT1M", name = "order-reconcile")
  @DistributedLock(name = "order-reconcile-lock", lease = "PT30S")
  public void reconcile() {
    reconcileTicks.incrementAndGet();
  }

  public int reconcileTicks() {
    return reconcileTicks.get();
  }
}
