package io.kestrel.perf.simulations;

import static io.gatling.javaapi.core.CoreDsl.rampUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.scenario;
import static io.gatling.javaapi.http.HttpDsl.http;

import java.time.Duration;

import io.gatling.javaapi.core.ScenarioBuilder;
import io.gatling.javaapi.core.Simulation;
import io.gatling.javaapi.http.HttpProtocolBuilder;

public class RampSimulation extends Simulation {

  HttpProtocolBuilder httpProtocol =
      http.baseUrl("http://127.0.0.1:8080")
          .acceptHeader("text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
          .doNotTrackHeader("1")
          .acceptLanguageHeader("en-US,en;q=0.5")
          .acceptEncodingHeader("gzip, deflate")
          .userAgentHeader("Gatling/KestrelPerformanceTest");

  ScenarioBuilder scn =
      scenario("Ramp Kestrel Scenario").exec(http("request_1_ramp").get("/hello"));

  {
    setUp(scn.injectOpen(rampUsersPerSec(1000).to(5000).during(Duration.ofMinutes(2))))
        .protocols(httpProtocol);
  }
}
