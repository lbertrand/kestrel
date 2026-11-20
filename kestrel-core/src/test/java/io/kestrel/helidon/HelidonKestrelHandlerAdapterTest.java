package io.kestrel.helidon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import io.kestrel.Config;
import io.kestrel.ConfigRequestHandler;
import io.kestrel.ExceptionMapper;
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

  private HelidonKestrelHandlerAdapter adapter;

  @BeforeEach
  void setUp() {
    adapter = new HelidonKestrelHandlerAdapter(config);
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

  @Test
  void testHandledExceptionDoesNotPropagate() throws Exception {
    AtomicBoolean mapped = new AtomicBoolean(false);
    ExceptionMapper mapper =
        (ex, req, res) -> {
          mapped.set(true);
          return true;
        };
    var adapterWithMapper = new HelidonKestrelHandlerAdapter(config, mapper);
    var helidonReq = mock(ServerRequest.class);
    var helidonRes = mock(ServerResponse.class);
    var kestrelHandler = mock(RequestHandler.class);
    doThrow(new IllegalStateException("boom")).when(kestrelHandler).handle(any(), any());

    var route = new Router.Route(HttpMethod.GET, "/", kestrelHandler, List.of());
    adapterWithMapper.adapt(route).handle(helidonReq, helidonRes);

    assertThat(mapped).isTrue();
  }

  @Test
  void testUnhandledExceptionRethrowsCleanly() throws Exception {
    var helidonReq = mock(ServerRequest.class);
    var helidonRes = mock(ServerResponse.class);

    RequestHandler checkedHandler = (req, res) -> sneakyThrow(new IOException("checked"));
    assertThatThrownBy(
            () ->
                adapter
                    .adapt(new Router.Route(HttpMethod.GET, "/", checkedHandler, List.of()))
                    .handle(helidonReq, helidonRes))
        .isInstanceOf(IOException.class)
        .hasMessage("checked");

    RequestHandler errorHandler =
        (req, res) -> {
          throw new AssertionError("fatal");
        };
    assertThatThrownBy(
            () ->
                adapter
                    .adapt(new Router.Route(HttpMethod.GET, "/", errorHandler, List.of()))
                    .handle(helidonReq, helidonRes))
        .isInstanceOf(AssertionError.class)
        .hasMessage("fatal");

    RequestHandler directThrowableHandler = (req, res) -> sneakyThrow(new DirectThrowable("raw"));
    assertThatThrownBy(
            () ->
                adapter
                    .adapt(new Router.Route(HttpMethod.GET, "/", directThrowableHandler, List.of()))
                    .handle(helidonReq, helidonRes))
        .isInstanceOf(RuntimeException.class)
        .hasCauseInstanceOf(DirectThrowable.class);
  }

  @SuppressWarnings("unchecked")
  private static <T extends Throwable> void sneakyThrow(Throwable throwable) throws T {
    throw (T) throwable;
  }

  private static final class DirectThrowable extends Throwable {
    private DirectThrowable(String message) {
      super(message);
    }
  }
}
