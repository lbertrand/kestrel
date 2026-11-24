package io.kestrel.perf.simulations;

import static io.gatling.javaapi.core.CoreDsl.constantUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.rampUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.scenario;
import static io.gatling.javaapi.http.HttpDsl.http;

import java.time.Duration;

import io.gatling.javaapi.core.ScenarioBuilder;
import io.gatling.javaapi.core.Simulation;
import io.gatling.javaapi.http.HttpProtocolBuilder;

public class JsonSimulation extends Simulation {

  HttpProtocolBuilder httpProtocol = KestrelHttpProtocol.forAccept("application/json");

  ScenarioBuilder scn =
      scenario("Json Kestrel Scenario").exec(http("request_json").get("/products"));

  {
    setUp(
            scn.injectOpen(
                // 1. Warm-up phase
                rampUsersPerSec(1).to(250).during(Duration.ofSeconds(20)),
                // 2. Steady-state phase: 1000 users per sec
                constantUsersPerSec(1000).during(Duration.ofMinutes(1))))
        .protocols(httpProtocol);
  }
}
