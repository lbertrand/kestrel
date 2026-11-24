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

/** Gatling simulation exercising HikariCP virtual-thread JDBC routes under /notes. */
public class JdbcSimulation extends Simulation {

  HttpProtocolBuilder httpProtocol = KestrelHttpProtocol.forAccept("application/json");

  ScenarioBuilder scn =
      scenario("JDBC Kestrel Scenario")
          .exec(
              randomSwitch()
                  .on(
                      percent(80.0)
                          .then(
                              exec(
                                  http("request_notes_list")
                                      .get("/notes")
                                      .check(status().is(200)))),
                      percent(20.0)
                          .then(
                              exec(
                                  http("request_notes_create")
                                      .post("/notes")
                                      .header("Content-Type", "application/json")
                                      .body(
                                          StringBody(
                                              "{\"title\":\"Audit Note\",\"body\":\"JDBC virtual"
                                                  + " thread test\"}"))
                                      .check(status().is(201))))));

  {
    setUp(
            scn.injectOpen(
                rampUsersPerSec(1).to(150).during(Duration.ofSeconds(10)),
                constantUsersPerSec(300).during(Duration.ofSeconds(20))))
        .protocols(httpProtocol);
  }
}
