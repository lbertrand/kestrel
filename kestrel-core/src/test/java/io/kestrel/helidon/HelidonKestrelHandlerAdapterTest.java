package io.kestrel.helidon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import io.kestrel.Config;
import io.kestrel.ConfigRequestHandler;
import io.kestrel.ExceptionMapper;
import io.kestrel.HttpMethod;
import io.kestrel.RequestHandler;
import io.kestrel.Response;
import io.kestrel.ResponseHandler;
import io.kestrel.Router;
import io.kestrel.TraceContext;
import io.kestrel.http.HttpHeaderNames;
import io.kestrel.media.MediaWriter;

import io.helidon.http.HeaderNames;
import io.helidon.http.ServerRequestHeaders;
import io.helidon.webserver.http.ServerRequest;
import io.helidon.webserver.http.ServerResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
@org.jspecify.annotations.NullUnmarked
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
  void testScopedExceptionMapperOverridesGlobalAndFallsThrough() throws Exception {
    AtomicBoolean globalCalled = new AtomicBoolean(false);
    AtomicBoolean scopedCalled = new AtomicBoolean(false);
    ExceptionMapper globalMapper =
        (ex, req, res) -> {
          globalCalled.set(true);
          return ex instanceof IllegalStateException;
        };
    ExceptionMapper scopedMapper =
        (ex, req, res) -> {
          if (ex instanceof IllegalArgumentException) {
            scopedCalled.set(true);
            return true;
          }
          return false;
        };

    var adapterWithMappers = new HelidonKestrelHandlerAdapter(config, globalMapper);
    var helidonReq = mock(ServerRequest.class);
    var helidonRes = mock(ServerResponse.class);

    RequestHandler argThrower =
        (req, res) -> {
          throw new IllegalArgumentException("bad");
        };
    adapterWithMappers
        .adapt(
            new Router.Route(
                HttpMethod.GET, "/scoped", argThrower, List.of(), List.of(scopedMapper)))
        .handle(helidonReq, helidonRes);
    assertThat(scopedCalled).isTrue();
    assertThat(globalCalled).isFalse();

    RequestHandler stateThrower =
        (req, res) -> {
          throw new IllegalStateException("fallthrough");
        };
    adapterWithMappers
        .adapt(
            new Router.Route(
                HttpMethod.GET, "/scoped", stateThrower, List.of(), List.of(scopedMapper)))
        .handle(helidonReq, helidonRes);
    assertThat(globalCalled).isTrue();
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

  @Test
  void testAdaptResponseHandlerModes() throws Exception {
    var helidonReq = mock(ServerRequest.class);
    var helidonRes = mock(ServerResponse.class);
    MediaWriter<String> writer = mock(MediaWriter.class);
    var out = new ByteArrayOutputStream();
    when(writer.contentType()).thenReturn("application/json");
    when(helidonRes.outputStream()).thenReturn(out);

    ResponseHandler writerHandler =
        req -> Response.status(202).header("X-Id", "1").body("v", writer);
    adapter
        .adapt(new Router.Route(HttpMethod.POST, "/", writerHandler, List.of()))
        .handle(helidonReq, helidonRes);
    verify(helidonRes).status(202);
    verify(helidonRes).header("X-Id", "1");
    verify(writer).write("v", out);

    var emptyRes = mock(ServerResponse.class);
    ResponseHandler emptyHandler = req -> Response.noContent();
    adapter
        .adapt(new Router.Route(HttpMethod.DELETE, "/", emptyHandler, List.of()))
        .handle(helidonReq, emptyRes);
    verify(emptyRes).status(204);
    verify(emptyRes).send();

    var textRes = mock(ServerResponse.class);
    ResponseHandler textHandler = req -> Response.ok("hi");
    adapter
        .adapt(new Router.Route(HttpMethod.GET, "/", textHandler, List.of()))
        .handle(helidonReq, textRes);
    verify(textRes).status(200);
    verify(textRes).send("hi");
  }

  @Test
  void testAdaptResponseHandlerRejectsNullAndUnmappedObjectBody() {
    var helidonReq = mock(ServerRequest.class);
    var helidonRes = mock(ServerResponse.class);

    ResponseHandler nullHandler = req -> null;
    assertThatThrownBy(
            () ->
                adapter
                    .adapt(new Router.Route(HttpMethod.GET, "/", nullHandler, List.of()))
                    .handle(helidonReq, helidonRes))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("returned null");

    ResponseHandler pojoWithoutWriter = req -> Response.ok(new Object());
    assertThatThrownBy(
            () ->
                adapter
                    .adapt(new Router.Route(HttpMethod.GET, "/", pojoWithoutWriter, List.of()))
                    .handle(helidonReq, helidonRes))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("requires a MediaWriter");
  }

  @Test
  void testTraceContextBoundFromTraceparentAndXTraceIdAndGenerated() throws Exception {
    String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
    var tpHeaders = mock(ServerRequestHeaders.class);
    when(tpHeaders.first(HeaderNames.create(HttpHeaderNames.TRACEPARENT)))
        .thenReturn(Optional.of(traceparent));

    var helidonReq = mock(ServerRequest.class);
    when(helidonReq.headers()).thenReturn(tpHeaders);
    var helidonRes = mock(ServerResponse.class);

    StringBuilder captured = new StringBuilder();
    adapter
        .adapt(
            new Router.Route(
                HttpMethod.GET,
                "/",
                (RequestHandler)
                    (req, res) ->
                        captured
                            .append(req.traceId())
                            .append("|")
                            .append(req.traceContext().orElseThrow().parentSpanId()),
                List.of()))
        .handle(helidonReq, helidonRes);
    assertThat(captured.toString()).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736|00f067aa0ba902b7");

    var xHeaders = mock(ServerRequestHeaders.class);
    when(xHeaders.first(HeaderNames.create(HttpHeaderNames.TRACEPARENT)))
        .thenReturn(Optional.empty());
    when(xHeaders.first(HeaderNames.create(HttpHeaderNames.X_TRACE_ID)))
        .thenReturn(Optional.of("custom-trace-42"));
    when(helidonReq.headers()).thenReturn(xHeaders);

    StringBuilder customCaptured = new StringBuilder();
    adapter
        .adapt(
            new Router.Route(
                HttpMethod.GET,
                "/",
                (RequestHandler) (req, res) -> customCaptured.append(req.traceId()),
                List.of()))
        .handle(helidonReq, helidonRes);
    assertThat(customCaptured.toString()).isEqualTo("custom-trace-42");
    assertThat(TraceContext.current()).isEmpty();
  }

  private static final class DirectThrowable extends Throwable {
    private DirectThrowable(String message) {
      super(message);
    }
  }
}
