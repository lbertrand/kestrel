package io.kestrel.aot.testing;

import io.kestrel.RouteProvider;
import io.kestrel.Router;

public class DummyRouteProvider implements RouteProvider {
  @Override
  public void configure(Router router) {
    router.get("/dummy", (req, res) -> res.ok("dummy"));
  }
}
