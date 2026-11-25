package io.kestrel.perf.simulations;

import static io.gatling.javaapi.core.CoreDsl.StringBody;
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

/** Gatling simulation exercising Phase 17 zero-reflection request validation. */
public class ValidationSimulation extends Simulation {

  HttpProtocolBuilder httpProtocol = KestrelHttpProtocol.forAccept("application/json");

  ScenarioBuilder scn =
      scenario("Validation Kestrel Scenario")
          .exec(
              randomSwitch()
                  .on(
                      percent(80.0)
                          .then(
                              exec(
                                  http("request_validated_ok")
                                      .post("/products/validated")
                                      .header("Content-Type", "application/json")
                                      .body(
                                          StringBody("{\"name\":\"Valid Widget\",\"price\":19.99}"))
                                      .check(status().is(201)))),
                      percent(20.0)
                          .then(
                              exec(
                                  http("request_validated_invalid")
                                      .post("/products/validated")
                                      .header("Content-Type", "application/json")
                                      .body(StringBody("{\"name\":\"\",\"price\":-1}"))
                                      .check(status().is(400))))));

  {
    setUp(
            scn.injectOpen(
                rampUsersPerSec(1).to(150).during(Duration.ofSeconds(10)),
                constantUsersPerSec(300).during(Duration.ofSeconds(20))))
        .protocols(httpProtocol);
  }
}
