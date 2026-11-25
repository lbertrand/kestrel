package io.kestrel.perf.simulations;

import static io.gatling.javaapi.core.CoreDsl.bodyString;
import static io.gatling.javaapi.core.CoreDsl.constantUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.exec;
import static io.gatling.javaapi.core.CoreDsl.percent;
import static io.gatling.javaapi.core.CoreDsl.rampUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.randomSwitch;
import static io.gatling.javaapi.core.CoreDsl.scenario;
import static io.gatling.javaapi.http.HttpDsl.http;
import static io.gatling.javaapi.http.HttpDsl.status;

import java.time.Duration;

import io.gatling.javaapi.core.ScenarioBuilder;
import io.gatling.javaapi.core.Simulation;
import io.gatling.javaapi.http.HttpProtocolBuilder;

/** Gatling simulation exercising Phase 18 observability health and ScopedValue trace context. */
public class ObservabilitySimulation extends Simulation {

  HttpProtocolBuilder httpProtocol = KestrelHttpProtocol.forAccept("*/*");

  ScenarioBuilder scn =
      scenario("Observability Kestrel Scenario")
          .exec(
              randomSwitch()
                  .on(
                      percent(50.0)
                          .then(
                              exec(
                                  http("request_trace_propagated")
                                      .get("/products/trace")
                                      .header(
                                          "traceparent",
                                          "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01")
                                      .check(status().is(200))
                                      .check(bodyString().is("4bf92f3577b34da6a3ce929d0e0e4736")))),
                      percent(30.0)
                          .then(
                              exec(
                                  http("request_trace_generated")
                                      .get("/products/trace")
                                      .check(status().is(200)))),
                      percent(20.0)
                          .then(
                              exec(
                                  http("request_health_ready")
                                      .get("/observe/health/ready")
                                      .check(status().is(200))))));

  {
    setUp(
            scn.injectOpen(
                rampUsersPerSec(1).to(150).during(Duration.ofSeconds(10)),
                constantUsersPerSec(300).during(Duration.ofSeconds(20))))
        .protocols(httpProtocol);
  }
}
