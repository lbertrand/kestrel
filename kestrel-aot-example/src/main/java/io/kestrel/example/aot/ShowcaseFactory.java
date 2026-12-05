package io.kestrel.example.aot;

import io.kestrel.aot.annotations.Bean;
import io.kestrel.aot.annotations.Factory;
import io.kestrel.locks.InMemoryLockManager;
import io.kestrel.locks.LockManager;
import io.kestrel.messaging.InMemoryMessageBus;
import io.kestrel.websocket.WebSocketRooms;

/** Compile-time factory wiring messaging, locking, and WebSocket room beans for the showcase. */
@Factory
public class ShowcaseFactory {

  /** Provides the in-memory message bus used by {@code @MessageListener} and outbox relay. */
  @Bean
  public InMemoryMessageBus messageBus() {
    return InMemoryMessageBus.create();
  }

  /** Provides the distributed lock manager used by {@code @DistributedLock} tasks. */
  @Bean
  public LockManager lockManager() {
    return InMemoryLockManager.create();
  }

  /** Provides the concurrent WebSocket room registry. */
  @Bean
  public WebSocketRooms webSocketRooms() {
    return WebSocketRooms.create();
  }
}
