package io.kestrel.perf.simulations;

import static io.gatling.javaapi.core.CoreDsl.constantUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.rampUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.scenario;
import static io.gatling.javaapi.core.CoreDsl.substring;
import static io.gatling.javaapi.http.HttpDsl.http;
import static io.gatling.javaapi.http.HttpDsl.status;

import java.time.Duration;

import io.gatling.javaapi.core.ScenarioBuilder;
import io.gatling.javaapi.core.Simulation;
import io.gatling.javaapi.http.HttpProtocolBuilder;

public class LiveConfigSimulation extends Simulation {

  HttpProtocolBuilder httpProtocol = KestrelHttpProtocol.forAccept("application/json");

  ScenarioBuilder scn =
      scenario("Live Config Kestrel Scenario")
          .exec(
              http("request_config_live")
                  .get("/config/live")
                  .check(status().is(200))
                  .check(substring("\"maxConnections\":32").exists()));

  {
    setUp(
            scn.injectOpen(
                rampUsersPerSec(1).to(250).during(Duration.ofSeconds(20)),
                constantUsersPerSec(1000).during(Duration.ofSeconds(30))))
        .protocols(httpProtocol);
  }
}
