package io.kestrel.websocket;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

import io.kestrel.media.MediaWriter;

/**
 * Thread-safe room registry for grouping and broadcasting to {@link WebSocketSession}s.
 *
 * <p>Instances are thread-safe and safe to share across virtual threads.
 */
public final class WebSocketRooms {

  private static final System.Logger LOGGER = System.getLogger(WebSocketRooms.class.getName());

  private final ConcurrentHashMap<String, Set<WebSocketSession>> rooms = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<String, Set<String>> sessionRooms = new ConcurrentHashMap<>();
  private final ReentrantLock membershipLock = new ReentrantLock();

  private WebSocketRooms() {}

  /** Creates a new empty {@link WebSocketRooms} registry. */
  public static WebSocketRooms create() {
    return new WebSocketRooms();
  }

  /** Adds {@code session} to {@code room} if the session is still open. */
  public void join(String room, WebSocketSession session) {
    String normalized = validateRoom(room);
    Objects.requireNonNull(session, "session must not be null");
    membershipLock.lock();
    try {
      if (!session.isOpen()) {
        return;
      }
      rooms.computeIfAbsent(normalized, ignored -> ConcurrentHashMap.newKeySet()).add(session);
      sessionRooms
          .computeIfAbsent(session.id(), ignored -> ConcurrentHashMap.newKeySet())
          .add(normalized);
    } finally {
      membershipLock.unlock();
    }
  }

  /** Removes {@code session} from {@code room}. */
  public void leave(String room, WebSocketSession session) {
    String normalized = validateRoom(room);
    Objects.requireNonNull(session, "session must not be null");
    membershipLock.lock();
    try {
      removeFromRoomLocked(normalized, session);
      Set<String> joined = sessionRooms.get(session.id());
      if (joined != null) {
        joined.remove(normalized);
        if (joined.isEmpty()) {
          sessionRooms.remove(session.id());
        }
      }
    } finally {
      membershipLock.unlock();
    }
  }

  /** Removes {@code session} from every room it has joined. */
  public void leaveAll(WebSocketSession session) {
    Objects.requireNonNull(session, "session must not be null");
    membershipLock.lock();
    try {
      Set<String> joined = sessionRooms.remove(session.id());
      if (joined == null || joined.isEmpty()) {
        return;
      }
      for (String room : joined) {
        removeFromRoomLocked(room, session);
      }
    } finally {
      membershipLock.unlock();
    }
  }

  private void removeFromRoomLocked(String room, WebSocketSession session) {
    Set<WebSocketSession> members = rooms.get(room);
    if (members != null) {
      members.remove(session);
      if (members.isEmpty()) {
        rooms.remove(room);
      }
    }
  }

  /** Broadcasts {@code text} to all open sessions in {@code room}, pruning closed peers. */
  public void broadcastText(String room, String text) {
    String normalized = validateRoom(room);
    Objects.requireNonNull(text, "text must not be null");
    Set<WebSocketSession> members = rooms.get(normalized);
    if (members == null || members.isEmpty()) {
      return;
    }
    for (WebSocketSession session : members) {
      if (!session.isOpen()) {
        leave(normalized, session);
        continue;
      }
      try {
        session.sendText(text);
      } catch (RuntimeException ex) {
        LOGGER.log(
            System.Logger.Level.DEBUG,
            "Failed to broadcast message to WebSocket session {0}",
            session.id(),
            ex);
        if (!session.isOpen()) {
          leave(normalized, session);
        }
      }
    }
  }

  /**
   * Serializes {@code payload} once with {@code writer} and broadcasts the resulting text frame to
   * every open session in {@code room}.
   */
  public <T> void broadcast(String room, T payload, MediaWriter<T> writer) {
    Objects.requireNonNull(payload, "payload must not be null");
    Objects.requireNonNull(writer, "writer must not be null");
    ByteArrayOutputStream out = new ByteArrayOutputStream(128);
    writer.write(payload, out);
    broadcastText(room, out.toString(StandardCharsets.UTF_8));
  }

  /** Returns the current number of sessions registered in {@code room}. */
  public int roomSize(String room) {
    String normalized = validateRoom(room);
    Set<WebSocketSession> members = rooms.get(normalized);
    return members == null ? 0 : members.size();
  }

  private static String validateRoom(String room) {
    if (room == null || room.isBlank()) {
      throw new IllegalArgumentException("room must not be null or blank");
    }
    return room.trim();
  }
}
