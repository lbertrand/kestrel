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
import io.kestrel.ProblemDetail;
import io.kestrel.RequestHandler;
import io.kestrel.Response;
import io.kestrel.ResponseHandler;
import io.kestrel.RouteHandler;
import io.kestrel.Router;
import io.kestrel.TraceContext;
import io.kestrel.concurrency.BulkheadFullException;
import io.kestrel.exception.PayloadTooLargeException;
import io.kestrel.http.HttpHeaderNames;

import io.helidon.http.HeaderName;
import io.helidon.http.HeaderNames;
import io.helidon.webserver.http.ServerRequest;

/**
 * Adapts a Kestrel {@link RouteHandler} to a Helidon {@link io.helidon.webserver.http.Handler}.
 * This class encapsulates the logic for handling the different types of Kestrel handlers.
 */
class HelidonKestrelHandlerAdapter {

  private static final HeaderName TRACEPARENT_HEADER =
      HeaderNames.create(HttpHeaderNames.TRACEPARENT);
  private static final HeaderName X_TRACE_ID_HEADER =
      HeaderNames.create(HttpHeaderNames.X_TRACE_ID);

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
    final List<KestrelFilter> filters = route.filters();
    final boolean hasFilters = !filters.isEmpty();
    final RouteHandler handler = route.handler();
    final List<ExceptionMapper> scopedMappers = route.exceptionMappers();
    return (helidonReq, helidonRes) -> {
      var traceContext = resolveTraceContext(helidonReq);
      var kestrelReq = new HelidonKestrelRequest(helidonReq);
      var kestrelRes = new HelidonKestrelResponse(helidonRes);

      traceContext.call(
          () -> {
            try {
              if (hasFilters) {
                new FilterChainImpl(
                        this, scopedMappers, filters, handler, kestrelReq, kestrelRes, this.config)
                    .next();
              } else {
                dispatchHandler(handler, kestrelReq, kestrelRes, this.config);
              }
            } catch (Throwable ex) {
              if (!tryMapException(scopedMappers, ex, kestrelReq, kestrelRes)) {
                rethrowUnhandled(ex);
              }
            }
            return null;
          });
    };
  }

  private static void dispatchHandler(
      RouteHandler handler, KestrelRequest req, KestrelResponse res, Config config) {
    switch (handler) {
      case RequestHandler rh -> rh.handle(req, res);
      case ConfigRequestHandler crh -> crh.handle(req, res, config);
      case ResponseHandler rsh -> writeResponse(rsh.handle(req), res);
    }
  }

  private static TraceContext resolveTraceContext(ServerRequest helidonReq) {
    var headers = helidonReq.headers();
    if (headers == null) {
      return TraceContext.create();
    }
    var traceparent = headers.first(TRACEPARENT_HEADER);
    if (traceparent.isPresent()) {
      var parsed = TraceContext.fromTraceparent(traceparent.get());
      if (parsed.isPresent()) {
        return parsed.get();
      }
    }
    var traceId = headers.first(X_TRACE_ID_HEADER);
    if (traceId.isPresent()) {
      var parsed = TraceContext.fromTraceId(traceId.get());
      if (parsed.isPresent()) {
        return parsed.get();
      }
    }
    return TraceContext.create();
  }

  private boolean tryMapException(
      List<ExceptionMapper> scopedMappers,
      Throwable ex,
      KestrelRequest kestrelReq,
      KestrelResponse kestrelRes) {
    if (handleException(scopedMappers, ex, kestrelReq, kestrelRes)) {
      return true;
    }
    if (ex instanceof BulkheadFullException bfe) {
      kestrelRes.problem(ProblemDetail.of(503, "Service Unavailable", bfe.getMessage()));
      return true;
    }
    if (ex instanceof PayloadTooLargeException ptle) {
      kestrelRes.problem(ProblemDetail.of(413, "Payload Too Large", ptle.getMessage()));
      return true;
    }
    return false;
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

    private final HelidonKestrelHandlerAdapter adapter;
    private final List<ExceptionMapper> scopedMappers;
    private final List<KestrelFilter> filters;
    private final RouteHandler handler;
    private final KestrelRequest request;
    private final KestrelResponse response;
    private final Config config;
    private int index;

    FilterChainImpl(
        HelidonKestrelHandlerAdapter adapter,
        List<ExceptionMapper> scopedMappers,
        List<KestrelFilter> filters,
        RouteHandler handler,
        KestrelRequest request,
        KestrelResponse response,
        Config config) {
      this(adapter, scopedMappers, filters, handler, request, response, config, 0);
    }

    @Override
    public void next() {
      next(request, response);
    }

    @Override
    public void next(KestrelRequest nextRequest, KestrelResponse nextResponse) {
      if (index < filters.size()) {
        KestrelFilter current = filters.get(index++);
        FilterChainImpl downstream =
            new FilterChainImpl(
                adapter, scopedMappers, filters, handler, nextRequest, nextResponse, config, index);
        current.filter(nextRequest, nextResponse, downstream);
      } else {
        try {
          dispatchHandler(handler, nextRequest, nextResponse, config);
        } catch (Throwable ex) {
          if (!adapter.tryMapException(scopedMappers, ex, nextRequest, nextResponse)) {
            if (ex instanceof RuntimeException runtime) {
              throw runtime;
            }
            if (ex instanceof Error err) {
              throw err;
            }
            throw new RuntimeException(ex);
          }
        }
      }
    }

    private FilterChainImpl(
        HelidonKestrelHandlerAdapter adapter,
        List<ExceptionMapper> scopedMappers,
        List<KestrelFilter> filters,
        RouteHandler handler,
        KestrelRequest request,
        KestrelResponse response,
        Config config,
        int index) {
      this.adapter = adapter;
      this.scopedMappers = scopedMappers;
      this.filters = filters;
      this.handler = handler;
      this.request = request;
      this.response = response;
      this.config = config;
      this.index = index;
    }
  }

  private static void writeResponse(Response<?> result, KestrelResponse res) {
    if (result == null) {
      throw new IllegalStateException("ResponseHandler returned null");
    }
    res.status(result.status());
    if (!result.headers().isEmpty()) {
      result.headers().forEach(res::header);
    }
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
