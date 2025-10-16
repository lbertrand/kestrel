package io.kestrel.helidon;

import static org.mockito.Mockito.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.List;

import io.kestrel.Config;
import io.kestrel.ConfigRequestHandler;
import io.kestrel.HttpMethod;
import io.kestrel.RequestHandler;
import io.kestrel.Router;

import io.helidon.webserver.http.ServerRequest;
import io.helidon.webserver.http.ServerResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class HelidonKestrelHandlerAdapterTest {

  @Mock private Config config;

  @Mock private io.helidon.http.media.MediaContext mediaContext;

  private HelidonKestrelHandlerAdapter adapter;

  @BeforeEach
  void setUp() {
    adapter = new HelidonKestrelHandlerAdapter(config, mediaContext);
  }

  @Test
  void testAdaptRequestHandler() throws Exception {
    var helidonReq = mock(ServerRequest.class);
    var helidonRes = mock(ServerResponse.class);
    var kestrelHandler = mock(RequestHandler.class);

    var route = new Router.Route(HttpMethod.GET, "/", kestrelHandler, List.of());
    var handler = adapter.adapt(route);
    handler.handle(helidonReq, helidonRes);

    verify(kestrelHandler, times(1))
        .handle(any(HelidonKestrelRequest.class), any(HelidonKestrelResponse.class));
  }

  @Test
  void testAdaptConfigRequestHandler() throws Exception {
    var helidonReq = mock(ServerRequest.class);
    var helidonRes = mock(ServerResponse.class);
    var kestrelHandler = mock(ConfigRequestHandler.class);

    var route = new Router.Route(HttpMethod.GET, "/", kestrelHandler, List.of());
    var handler = adapter.adapt(route);
    handler.handle(helidonReq, helidonRes);

    verify(kestrelHandler, times(1))
        .handle(
            any(HelidonKestrelRequest.class), any(HelidonKestrelResponse.class), any(Config.class));
  }
}
