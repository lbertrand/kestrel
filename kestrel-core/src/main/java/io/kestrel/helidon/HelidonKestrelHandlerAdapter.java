package io.kestrel.helidon;

import java.util.List;
import java.util.Objects;

import io.kestrel.Config;
import io.kestrel.ConfigRequestHandler;
import io.kestrel.ExceptionMapper;
import io.kestrel.FilterChain;
import io.kestrel.KestrelFilter;
import io.kestrel.KestrelRequest;
import io.kestrel.KestrelResponse;
import io.kestrel.RequestHandler;
import io.kestrel.Response;
import io.kestrel.ResponseHandler;
import io.kestrel.RouteHandler;
import io.kestrel.Router;
import io.kestrel.TraceContext;
import io.kestrel.http.HttpHeaderNames;

import io.helidon.http.HeaderNames;
import io.helidon.webserver.http.ServerRequest;

/**
 * Adapts a Kestrel {@link RouteHandler} to a Helidon {@link io.helidon.webserver.http.Handler}.
 * This class encapsulates the logic for handling the different types of Kestrel handlers.
 */
class HelidonKestrelHandlerAdapter {

  private final Config config;
  private final ExceptionMapper exceptionMapper;

  HelidonKestrelHandlerAdapter(Config config) {
    this(config, (throwable, request, response) -> false);
  }

  HelidonKestrelHandlerAdapter(Config config, ExceptionMapper exceptionMapper) {
    this.config = config;
    this.exceptionMapper =
        Objects.requireNonNull(exceptionMapper, "exceptionMapper must not be null");
  }

  /**
   * Adapts the given Kestrel route to a Helidon handler.
   *
   * @param route The Kestrel route to adapt.
   * @return A Helidon handler instance.
   */
  io.helidon.webserver.http.Handler adapt(Router.Route route) {
    return (helidonReq, helidonRes) -> {
      var traceContext = resolveTraceContext(helidonReq);
      var kestrelReq = new HelidonKestrelRequest(helidonReq);
      var kestrelRes = new HelidonKestrelResponse(helidonRes);

      traceContext.call(
          () -> {
            try {
              new FilterChainImpl(
                      route.filters(), route.handler(), kestrelReq, kestrelRes, this.config)
                  .next();
            } catch (Throwable ex) {
              if (!handleException(route.exceptionMappers(), ex, kestrelReq, kestrelRes)) {
                rethrowUnhandled(ex);
              }
            }
            return null;
          });
    };
  }

  private static TraceContext resolveTraceContext(ServerRequest helidonReq) {
    var headers = helidonReq.headers();
    if (headers == null) {
      return TraceContext.create();
    }
    return headers
        .first(HeaderNames.create(HttpHeaderNames.TRACEPARENT))
        .flatMap(TraceContext::fromTraceparent)
        .or(
            () ->
                headers
                    .first(HeaderNames.create(HttpHeaderNames.X_TRACE_ID))
                    .flatMap(TraceContext::fromTraceId))
        .orElseGet(TraceContext::create);
  }

  private boolean handleException(
      List<ExceptionMapper> scopedMappers,
      Throwable ex,
      KestrelRequest kestrelReq,
      KestrelResponse kestrelRes) {
    for (ExceptionMapper scoped : scopedMappers) {
      if (scoped.handle(ex, kestrelReq, kestrelRes)) {
        return true;
      }
    }
    return this.exceptionMapper.handle(ex, kestrelReq, kestrelRes);
  }

  private static void rethrowUnhandled(Throwable ex) throws Exception {
    if (ex instanceof Exception e) {
      throw e;
    }
    if (ex instanceof Error err) {
      throw err;
    }
    throw new RuntimeException(ex);
  }

  private static class FilterChainImpl implements FilterChain {

    private final List<KestrelFilter> filters;
    private final RouteHandler handler;
    private final KestrelRequest request;
    private final KestrelResponse response;
    private final Config config;
    private int index;

    FilterChainImpl(
        List<KestrelFilter> filters,
        RouteHandler handler,
        KestrelRequest request,
        KestrelResponse response,
        Config config) {
      this.filters = filters;
      this.handler = handler;
      this.request = request;
      this.response = response;
      this.config = config;
    }

    @Override
    public void next() {
      if (index < filters.size()) {
        filters.get(index++).filter(request, response, this);
      } else {
        switch (handler) {
          case RequestHandler rh -> rh.handle(request, response);
          case ConfigRequestHandler crh -> crh.handle(request, response, config);
          case ResponseHandler rsh -> writeResponse(rsh.handle(request), response);
        }
      }
    }
  }

  private static void writeResponse(Response<?> result, KestrelResponse res) {
    if (result == null) {
      throw new IllegalStateException("ResponseHandler returned null");
    }
    res.status(result.status());
    result.headers().forEach(res::header);
    Object body = result.body();
    if (body == null) {
      res.send();
    } else if (result.writer() != null) {
      sendWithWriter(result, res);
    } else if (body instanceof String text) {
      res.send(text);
    } else {
      throw new IllegalStateException(
          "Response body of type "
              + body.getClass().getName()
              + " requires a MediaWriter in programmatic mode");
    }
  }

  private static <T> void sendWithWriter(Response<T> response, KestrelResponse res) {
    res.send(
        java.util.Objects.requireNonNull(response.body()),
        java.util.Objects.requireNonNull(response.writer()));
  }
}
