package io.kestrel.perf.simulations;

import static io.gatling.javaapi.core.CoreDsl.bodyString;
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

/** Gatling simulation exercising Phase 21 HTTP primitives (@HeaderParam, @CookieParam, @Filter). */
public class HttpPrimitivesSimulation extends Simulation {

  HttpProtocolBuilder httpProtocol = KestrelHttpProtocol.forAccept("text/plain");

  ScenarioBuilder scn =
      scenario("HTTP Primitives Kestrel Scenario")
          .exec(
              randomSwitch()
                  .on(
                      percent(70.0)
                          .then(
                              exec(
                                  http("request_inspect_filtered")
                                      .get("/inspect")
                                      .header("X-Client", "gatling")
                                      .header("Cookie", "session=perf-session")
                                      .check(status().is(200))
                                      .check(header("X-Inspect-Filter").is("active"))
                                      .check(
                                          bodyString().is("GET:/inspect:gatling:perf-session")))),
                      percent(30.0)
                          .then(
                              exec(
                                  http("request_hello_unfiltered")
                                      .get("/hello")
                                      .check(status().is(200))
                                      .check(header("X-Inspect-Filter").notExists())))));

  {
    setUp(
            scn.injectOpen(
                rampUsersPerSec(1).to(150).during(Duration.ofSeconds(10)),
                constantUsersPerSec(300).during(Duration.ofSeconds(20))))
        .protocols(httpProtocol);
  }
}
