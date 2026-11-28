package io.kestrel.helidon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class HelidonKestrelHandlerAdapterTest {

  private Config config;
  private HelidonKestrelHandlerAdapter adapter;

  @BeforeEach
  void setUp() {
    config = Config.fromMap(Map.of());
    adapter = new HelidonKestrelHandlerAdapter(config);
  }

  @Test
  void testAdaptRequestHandler() throws Exception {
    var helidonReq = new FakeServerRequest();
    var helidonRes = new FakeServerResponse();
    AtomicInteger calls = new AtomicInteger();
    RequestHandler kestrelHandler =
        (req, res) -> {
          assertThat(req).isInstanceOf(HelidonKestrelRequest.class);
          assertThat(res).isInstanceOf(HelidonKestrelResponse.class);
          calls.incrementAndGet();
        };

    var route = new Router.Route(HttpMethod.GET, "/", kestrelHandler, List.of());
    adapter.adapt(route).handle(helidonReq, helidonRes);

    assertThat(calls.get()).isEqualTo(1);
  }

  @Test
  void testAdaptConfigRequestHandler() throws Exception {
    var helidonReq = new FakeServerRequest();
    var helidonRes = new FakeServerResponse();
    AtomicInteger calls = new AtomicInteger();
    ConfigRequestHandler kestrelHandler =
        (req, res, cfg) -> {
          assertThat(req).isInstanceOf(HelidonKestrelRequest.class);
          assertThat(res).isInstanceOf(HelidonKestrelResponse.class);
          assertThat(cfg).isSameAs(config);
          calls.incrementAndGet();
        };

    var route = new Router.Route(HttpMethod.GET, "/", kestrelHandler, List.of());
    adapter.adapt(route).handle(helidonReq, helidonRes);

    assertThat(calls.get()).isEqualTo(1);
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
    var helidonReq = new FakeServerRequest();
    var helidonRes = new FakeServerResponse();
    RequestHandler kestrelHandler =
        (req, res) -> {
          throw new IllegalStateException("boom");
        };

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
    var helidonReq = new FakeServerRequest();
    var helidonRes = new FakeServerResponse();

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
  void testUnhandledExceptionRethrowsCleanly() {
    var helidonReq = new FakeServerRequest();
    var helidonRes = new FakeServerResponse();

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
    var helidonReq = new FakeServerRequest();
    var out = new ByteArrayOutputStream();
    var helidonRes = new FakeServerResponse().outputStream(out);
    MediaWriter<String> writer =
        new MediaWriter<>() {
          @Override
          public String contentType() {
            return "application/json";
          }

          @Override
          public void write(String value, OutputStream target) {
            try {
              target.write(value.getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
              throw new IllegalStateException(e);
            }
          }
        };

    ResponseHandler writerHandler =
        req -> Response.status(202).header("X-Id", "1").body("v", writer);
    adapter
        .adapt(new Router.Route(HttpMethod.POST, "/", writerHandler, List.of()))
        .handle(helidonReq, helidonRes);
    assertThat(helidonRes.statusCode()).isEqualTo(202);
    assertThat(helidonRes.headerValues("X-Id")).containsExactly("1");
    assertThat(out.toString(StandardCharsets.UTF_8)).isEqualTo("v");

    var emptyRes = new FakeServerResponse();
    ResponseHandler emptyHandler = req -> Response.noContent();
    adapter
        .adapt(new Router.Route(HttpMethod.DELETE, "/", emptyHandler, List.of()))
        .handle(helidonReq, emptyRes);
    assertThat(emptyRes.statusCode()).isEqualTo(204);
    assertThat(emptyRes.emptySendCount()).isEqualTo(1);

    var textRes = new FakeServerResponse();
    ResponseHandler textHandler = req -> Response.ok("hi");
    adapter
        .adapt(new Router.Route(HttpMethod.GET, "/", textHandler, List.of()))
        .handle(helidonReq, textRes);
    assertThat(textRes.statusCode()).isEqualTo(200);
    assertThat(textRes.sentStrings()).containsExactly("hi");
  }

  @Test
  void testAdaptResponseHandlerRejectsNullAndUnmappedObjectBody() {
    var helidonReq = new FakeServerRequest();
    var helidonRes = new FakeServerResponse();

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
    var helidonReq =
        new FakeServerRequest()
            .headers(
                FakeServerRequest.headersFromMap(
                    Map.of(HttpHeaderNames.TRACEPARENT, List.of(traceparent))));
    var helidonRes = new FakeServerResponse();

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

    helidonReq.headers(
        FakeServerRequest.headersFromMap(
            Map.of(HttpHeaderNames.X_TRACE_ID, List.of("custom-trace-42"))));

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
