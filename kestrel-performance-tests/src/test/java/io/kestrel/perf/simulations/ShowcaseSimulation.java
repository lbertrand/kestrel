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
import static io.gatling.javaapi.http.HttpDsl.ws;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import io.gatling.javaapi.core.ChainBuilder;
import io.gatling.javaapi.core.ScenarioBuilder;
import io.gatling.javaapi.core.Simulation;
import io.gatling.javaapi.http.HttpProtocolBuilder;

/**
 * Gatling simulation exercising post-Security Kestrel features: Cache + Compression + ETag (304),
 * Idempotency + JDBC + Outbox + MessageBus, OpenAPI, and WebSockets.
 */
public class ShowcaseSimulation extends Simulation {

  HttpProtocolBuilder httpProtocol = KestrelHttpProtocol.forAccept("application/json");

  private static final ChainBuilder CACHED_ETAG_CHAIN =
      exec(session -> session.set("keyIdx", ThreadLocalRandom.current().nextInt(32)))
          .exec(
              http("request_showcase_cached")
                  .get("/showcase/cached/item-#{keyIdx}")
                  .check(status().is(200))
                  .check(header("ETag").saveAs("etag")))
          .exec(
              http("request_showcase_etag_304")
                  .get("/showcase/cached/item-#{keyIdx}")
                  .header("If-None-Match", "#{etag}")
                  .check(status().is(304)));

  private static final ChainBuilder IDEMPOTENT_ORDER_CHAIN =
      exec(session -> {
            String uuid = UUID.randomUUID().toString();
            return session.set("idemKey", "perf-" + uuid).set("orderId", "ord-" + uuid);
          })
          .exec(
              http("request_showcase_order_create")
                  .post("/showcase/orders")
                  .header("Content-Type", "application/json")
                  .header("Idempotency-Key", "#{idemKey}")
                  .body(
                      io.gatling.javaapi.core.CoreDsl.StringBody(
                          "{\"orderId\":\"#{orderId}\",\"item\":\"widget\"}"))
                  .check(status().is(201)))
          .exec(
              http("request_showcase_order_replay")
                  .post("/showcase/orders")
                  .header("Content-Type", "application/json")
                  .header("Idempotency-Key", "#{idemKey}")
                  .body(
                      io.gatling.javaapi.core.CoreDsl.StringBody(
                          "{\"orderId\":\"#{orderId}\",\"item\":\"widget\"}"))
                  .check(status().is(201))
                  .check(header("Idempotency-Replayed").is("true")));

  private static final ChainBuilder WEBSOCKET_CHAIN =
      exec(ws("ws_showcase_connect")
              .connect("/ws/showcase/perf")
              .await(5)
              .on(
                  ws.checkTextMessage("ws_joined")
                      .check(io.gatling.javaapi.core.CoreDsl.substring("joined:perf"))))
          .exec(
              ws("ws_showcase_echo")
                  .sendText("ping")
                  .await(5)
                  .on(
                      ws.checkTextMessage("ws_echo")
                          .check(io.gatling.javaapi.core.CoreDsl.substring("echo:ping"))))
          .exec(ws("ws_showcase_close").close());

  ScenarioBuilder scn =
      scenario("Showcase Multi-Feature Scenario")
          .exec(
              randomSwitch()
                  .on(
                      percent(35.0).then(CACHED_ETAG_CHAIN),
                      percent(25.0).then(IDEMPOTENT_ORDER_CHAIN),
                      percent(20.0)
                          .then(
                              exec(
                                  http("request_openapi_json")
                                      .get("/openapi.json")
                                      .check(status().is(200)))),
                      percent(10.0)
                          .then(
                              exec(
                                  http("request_showcase_events")
                                      .get("/showcase/events")
                                      .check(status().is(200)))),
                      percent(10.0).then(WEBSOCKET_CHAIN)));

  {
    setUp(
            scn.injectOpen(
                rampUsersPerSec(1).to(100).during(Duration.ofSeconds(10)),
                constantUsersPerSec(150).during(Duration.ofSeconds(20))))
        .protocols(httpProtocol);
  }
}
