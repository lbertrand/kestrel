package io.kestrel.websocket;

import io.helidon.webserver.WebServer;
import io.helidon.webserver.spi.ServerFeature;
import io.helidon.webserver.websocket.WsRouting;

/** Helidon {@link ServerFeature} registering Kestrel {@link WebSockets} endpoints. */
final class HelidonWebSocketServerFeature implements ServerFeature {

  private final WebSockets webSockets;

  HelidonWebSocketServerFeature(WebSockets webSockets) {
    this.webSockets = webSockets;
  }

  @Override
  public String name() {
    return "kestrel-websockets";
  }

  @Override
  public String type() {
    return "kestrel-websockets";
  }

  @Override
  public void setup(ServerFeatureContext context) {
    WsRouting.Builder wsRouting =
        context
            .socket(WebServer.DEFAULT_SOCKET_NAME)
            .routingBuilders()
            .routingBuilder(WsRouting.Builder.class, WsRouting::builder);
    for (WebSockets.EndpointRegistration reg : webSockets.endpoints()) {
      wsRouting.endpoint(
          reg.template().pattern(),
          () ->
              new HelidonWebSocketListener(
                  reg.template(),
                  reg.endpoint(),
                  reg.maxFrameBytes(),
                  reg.idleTimeout(),
                  webSockets.upgradeHandler(),
                  webSockets.allowedOrigins()));
    }
  }
}
