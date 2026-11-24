package io.kestrel.perf.simulations;

import static io.gatling.javaapi.core.CoreDsl.constantUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.rampUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.scenario;
import static io.gatling.javaapi.http.HttpDsl.http;

import java.time.Duration;

import io.gatling.javaapi.core.ScenarioBuilder;
import io.gatling.javaapi.core.Simulation;
import io.gatling.javaapi.http.HttpProtocolBuilder;

public class StressSimulation extends Simulation {

  HttpProtocolBuilder httpProtocol =
      KestrelHttpProtocol.forAccept(
          "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");

  ScenarioBuilder scn =
      scenario("Stress Kestrel Scenario").exec(http("request_1_stress").get("/hello"));

  {
    setUp(
            scn.injectOpen(
                // 1. Warm-up phase: Ramp up users to a steady rate over 30 seconds
                //    This allows the JVM and application to warm up without impacting measured
                // results.
                rampUsersPerSec(1).to(1000).during(Duration.ofSeconds(30)),
                // 2. Steady-state phase: Maintain the target load for 1 minute
                constantUsersPerSec(4000).during(Duration.ofMinutes(1))))
        .protocols(httpProtocol);
  }
}
