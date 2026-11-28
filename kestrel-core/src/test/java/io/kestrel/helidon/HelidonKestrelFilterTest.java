package io.kestrel.helidon;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import io.kestrel.Config;
import io.kestrel.HttpMethod;
import io.kestrel.KestrelFilter;
import io.kestrel.RequestHandler;
import io.kestrel.Router;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HelidonKestrelFilterTest {

  private FakeServerRequest helidonReq;
  private FakeServerResponse helidonRes;
  private HelidonKestrelHandlerAdapter adapter;

  @BeforeEach
  void setUp() {
    helidonReq = new FakeServerRequest();
    helidonRes = new FakeServerResponse();
    adapter = new HelidonKestrelHandlerAdapter(Config.fromMap(Map.of()));
  }

  @Test
  void filterShouldExecuteInOrder() throws Exception {
    List<String> executionOrder = new ArrayList<>();
    AtomicInteger callCount = new AtomicInteger(0);

    KestrelFilter filter1 =
        (req, res, chain) -> {
          executionOrder.add("filter1-before");
          chain.next();
          executionOrder.add("filter1-after");
        };

    KestrelFilter filter2 =
        (req, res, chain) -> {
          executionOrder.add("filter2-before");
          chain.next();
          executionOrder.add("filter2-after");
        };

    RequestHandler handler =
        (req, res) -> {
          executionOrder.add("handler");
          callCount.incrementAndGet();
        };

    var route = new Router.Route(HttpMethod.GET, "/", handler, List.of(filter1, filter2));
    var helidonHandler = adapter.adapt(route);

    helidonHandler.handle(helidonReq, helidonRes);

    assertThat(executionOrder)
        .containsExactly(
            "filter1-before", "filter2-before", "handler", "filter2-after", "filter1-after");
    assertThat(callCount.get()).isEqualTo(1);
  }

  @Test
  void filterCanAbortChain() throws Exception {
    AtomicInteger handlerCallCount = new AtomicInteger(0);

    KestrelFilter abortFilter = (req, res, chain) -> res.status(401); // No chain.next()

    RequestHandler handler = (req, res) -> handlerCallCount.incrementAndGet();

    var route = new Router.Route(HttpMethod.GET, "/", handler, List.of(abortFilter));
    var helidonHandler = adapter.adapt(route);

    helidonHandler.handle(helidonReq, helidonRes);

    assertThat(handlerCallCount.get()).isZero();
    assertThat(helidonRes.statusCode()).isEqualTo(401);
  }
}
