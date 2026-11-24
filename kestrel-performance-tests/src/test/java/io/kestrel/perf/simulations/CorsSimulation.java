package io.kestrel.perf.simulations;

import static io.gatling.javaapi.core.CoreDsl.constantUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.exec;
import static io.gatling.javaapi.core.CoreDsl.percent;
import static io.gatling.javaapi.core.CoreDsl.rampUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.randomSwitch;
import static io.gatling.javaapi.core.CoreDsl.scenario;
import static io.gatling.javaapi.http.HttpDsl.header;
import static io.gatling.javaapi.http.HttpDsl.http;
import static io.gatling.javaapi.http.HttpDsl.status;

import java.time.Duration;

import io.gatling.javaapi.core.ScenarioBuilder;
import io.gatling.javaapi.core.Simulation;
import io.gatling.javaapi.http.HttpProtocolBuilder;

public class CorsSimulation extends Simulation {

  HttpProtocolBuilder httpProtocol = KestrelHttpProtocol.forAccept("application/json");

  ScenarioBuilder scn =
      scenario("CORS Kestrel Scenario")
          .exec(
              randomSwitch()
                  .on(
                      percent(50.0)
                          .then(
                              exec(
                                  http("request_cors_get")
                                      .get("/hello")
                                      .header("Origin", "https://app.example.com")
                                      .check(status().is(200))
                                      .check(
                                          header("Access-Control-Allow-Origin")
                                              .is("https://app.example.com")))),
                      percent(50.0)
                          .then(
                              exec(
                                  http("request_cors_preflight")
                                      .options("/products")
                                      .header("Origin", "https://app.example.com")
                                      .header("Access-Control-Request-Method", "POST")
                                      .header("Access-Control-Request-Headers", "Content-Type")
                                      .check(status().is(204))
                                      .check(
                                          header("Access-Control-Allow-Origin")
                                              .is("https://app.example.com"))))));

  {
    setUp(
            scn.injectOpen(
                rampUsersPerSec(1).to(250).during(Duration.ofSeconds(20)),
                constantUsersPerSec(1000).during(Duration.ofSeconds(30))))
        .protocols(httpProtocol);
  }
}
