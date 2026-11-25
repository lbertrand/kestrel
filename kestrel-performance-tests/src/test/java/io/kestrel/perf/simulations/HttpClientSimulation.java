package io.kestrel.perf.simulations;

import static io.gatling.javaapi.core.CoreDsl.bodyString;
import static io.gatling.javaapi.core.CoreDsl.constantUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.exec;
import static io.gatling.javaapi.core.CoreDsl.rampUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.scenario;
import static io.gatling.javaapi.http.HttpDsl.header;
import static io.gatling.javaapi.http.HttpDsl.http;
import static io.gatling.javaapi.http.HttpDsl.status;

import java.time.Duration;

import io.gatling.javaapi.core.ScenarioBuilder;
import io.gatling.javaapi.core.Simulation;
import io.gatling.javaapi.http.HttpProtocolBuilder;

/** Gatling simulation exercising Phase 22 outbound HTTP client with TraceContext propagation. */
public class HttpClientSimulation extends Simulation {

  HttpProtocolBuilder httpProtocol = KestrelHttpProtocol.forAccept("text/plain");

  ScenarioBuilder scn =
      scenario("Outbound HTTP Client Kestrel Scenario")
          .exec(
              exec(
                  http("request_inspect_proxy")
                      .get("/inspect/proxy")
                      .header("X-Client", "gatling-proxy")
                      .header(
                          "traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01")
                      .check(status().is(200))
                      .check(header("X-Inspect-Filter").is("active"))
                      .check(bodyString().is("GET:/inspect:gatling-proxy:none"))));

  {
    setUp(
            scn.injectOpen(
                rampUsersPerSec(1).to(100).during(Duration.ofSeconds(10)),
                constantUsersPerSec(200).during(Duration.ofSeconds(20))))
        .protocols(httpProtocol);
  }
}
