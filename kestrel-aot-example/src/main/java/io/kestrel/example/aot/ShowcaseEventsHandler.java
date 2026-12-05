package io.kestrel.example.aot;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import io.kestrel.aot.annotations.Singleton;
import io.kestrel.aot.locks.DistributedLock;
import io.kestrel.aot.messaging.MessageListener;
import io.kestrel.aot.outbox.OutboxHandler;
import io.kestrel.aot.scheduling.Scheduled;
import io.kestrel.media.json.JsonCodec;
import io.kestrel.messaging.InMemoryMessageBus;

/**
 * Handles outbox relay dispatch, {@code @MessageListener} consumption, and {@code @Scheduled} +
 * {@code @DistributedLock} background maintenance.
 */
@Singleton
public class ShowcaseEventsHandler {

  private static final JsonCodec<ShowcaseEvent> EVENT_CODEC = JsonCodec.of(ShowcaseEvent.class);

  private final InMemoryMessageBus messageBus;
  private final CopyOnWriteArrayList<ShowcaseEvent> consumedEvents = new CopyOnWriteArrayList<>();
  private final AtomicInteger maintenanceTicks = new AtomicInteger();

  public ShowcaseEventsHandler(InMemoryMessageBus messageBus) {
    this.messageBus = messageBus;
  }

  /** Relays persisted outbox events onto the {@code showcase.events} message bus topic. */
  @OutboxHandler(eventType = "showcase.created")
  public void onOutboxEvent(ShowcaseEvent event) {
    messageBus.publishJson("showcase.events", event.id(), event, EVENT_CODEC);
  }

  /** Consumes events from {@code showcase.events} on virtual threads. */
  @MessageListener(topic = "showcase.events")
  public void onBusMessage(ShowcaseEvent event) {
    consumedEvents.add(event);
  }

  /** Periodic maintenance protected by a distributed lease lock. */
  @Scheduled(every = "PT1H", name = "showcase-maintenance")
  @DistributedLock(name = "showcase-maintenance-lock", lease = "PT30S")
  public void runMaintenance() {
    maintenanceTicks.incrementAndGet();
  }

  /** Returns an immutable snapshot of consumed events. */
  public List<ShowcaseEvent> consumedEvents() {
    return List.copyOf(consumedEvents);
  }

  /** Returns the number of completed maintenance ticks. */
  public int maintenanceTicks() {
    return maintenanceTicks.get();
  }
}
