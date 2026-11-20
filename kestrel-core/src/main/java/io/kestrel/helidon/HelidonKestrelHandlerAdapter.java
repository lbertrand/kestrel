package io.kestrel.helidon;

import java.util.List;

import io.kestrel.Config;
import io.kestrel.ConfigRequestHandler;
import io.kestrel.FilterChain;
import io.kestrel.KestrelFilter;
import io.kestrel.KestrelRequest;
import io.kestrel.KestrelResponse;
import io.kestrel.RequestHandler;
import io.kestrel.RouteHandler;
import io.kestrel.Router;

/**
 * Adapts a Kestrel {@link RouteHandler} to a Helidon {@link io.helidon.webserver.http.Handler}.
 * This class encapsulates the logic for handling the different types of Kestrel handlers.
 */
class HelidonKestrelHandlerAdapter {

  private final Config config;

  HelidonKestrelHandlerAdapter(Config config) {
    this.config = config;
  }

  /**
   * Adapts the given Kestrel route to a Helidon handler.
   *
   * @param route The Kestrel route to adapt.
   * @return A Helidon handler instance.
   */
  io.helidon.webserver.http.Handler adapt(Router.Route route) {
    return (helidonReq, helidonRes) -> {
      var kestrelReq = new HelidonKestrelRequest(helidonReq);
      var kestrelRes = new HelidonKestrelResponse(helidonRes);

      new FilterChainImpl(route.filters(), route.handler(), kestrelReq, kestrelRes, this.config)
          .next();
    };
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
          default -> throw new IllegalStateException("Unknown handler type: " + handler.getClass());
        }
      }
    }
  }
}
