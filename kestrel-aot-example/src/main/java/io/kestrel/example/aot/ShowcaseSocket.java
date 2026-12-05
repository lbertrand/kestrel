package io.kestrel.example.aot;

import io.kestrel.aot.annotations.Singleton;
import io.kestrel.aot.websocket.OnClose;
import io.kestrel.aot.websocket.OnMessage;
import io.kestrel.aot.websocket.OnOpen;
import io.kestrel.aot.websocket.WebSocket;
import io.kestrel.websocket.WebSocketCloseReason;
import io.kestrel.websocket.WebSocketRooms;
import io.kestrel.websocket.WebSocketSession;

/** AOT-compiled WebSocket endpoint demonstrating room joins and virtual-thread text echo. */
@Singleton
@WebSocket("/ws/showcase/{room}")
public class ShowcaseSocket {

  private final WebSocketRooms rooms;

  public ShowcaseSocket(WebSocketRooms rooms) {
    this.rooms = rooms;
  }

  @OnOpen
  public void onOpen(WebSocketSession session) {
    String room = session.pathParam("room").orElse("default");
    rooms.join(room, session);
    session.sendText("joined:" + room);
  }

  @OnMessage
  public void onText(WebSocketSession session, String message) {
    session.sendText("echo:" + message);
  }

  @OnClose
  public void onClose(WebSocketSession session, WebSocketCloseReason reason) {
    rooms.leaveAll(session);
  }
}
