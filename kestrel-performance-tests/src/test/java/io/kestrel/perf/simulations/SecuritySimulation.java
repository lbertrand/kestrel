package io.kestrel.perf.simulations;

import static io.gatling.javaapi.core.CoreDsl.constantUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.exec;
import static io.gatling.javaapi.core.CoreDsl.percent;
import static io.gatling.javaapi.core.CoreDsl.rampUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.randomSwitch;
import static io.gatling.javaapi.core.CoreDsl.scenario;
import static io.gatling.javaapi.http.HttpDsl.http;
import static io.gatling.javaapi.http.HttpDsl.status;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import io.gatling.javaapi.core.ScenarioBuilder;
import io.gatling.javaapi.core.Simulation;
import io.gatling.javaapi.http.HttpProtocolBuilder;

/**
 * Gatling simulation exercising zero-reflection JWT authentication and {@code @RequiresPermission}.
 */
public class SecuritySimulation extends Simulation {

  private static final String SECRET = "kestrel-example-dev-secret-key-32b!";
  private static final String BEARER_HEADER = "Bearer " + mintAdminJwt();

  HttpProtocolBuilder httpProtocol = KestrelHttpProtocol.forAccept("application/json");

  ScenarioBuilder scn =
      scenario("Security JWT & RBAC Scenario")
          .exec(
              randomSwitch()
                  .on(
                      percent(60.0)
                          .then(
                              exec(
                                  http("request_secure_me")
                                      .get("/secure/me")
                                      .header("Authorization", BEARER_HEADER)
                                      .check(status().is(200)))),
                      percent(40.0)
                          .then(
                              exec(
                                  http("request_secure_orders")
                                      .get("/secure/orders")
                                      .header("Authorization", BEARER_HEADER)
                                      .check(status().is(200))))));

  {
    setUp(
            scn.injectOpen(
                rampUsersPerSec(1).to(150).during(Duration.ofSeconds(10)),
                constantUsersPerSec(300).during(Duration.ofSeconds(20))))
        .protocols(httpProtocol);
  }

  private static String mintAdminJwt() {
    try {
      Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
      String header = enc.encodeToString("{\"alg\":\"HS256\"}".getBytes(StandardCharsets.UTF_8));
      long exp = Instant.now().plusSeconds(3600).getEpochSecond();
      String payload =
          enc.encodeToString(
              ("{\"sub\":\"perf-user\",\"roles\":[\"ADMIN\"],\"exp\":" + exp + "}")
                  .getBytes(StandardCharsets.UTF_8));
      String input = header + "." + payload;
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
      return input + "." + enc.encodeToString(mac.doFinal(input.getBytes(StandardCharsets.UTF_8)));
    } catch (Exception e) {
      throw new IllegalStateException("Failed to mint simulation JWT", e);
    }
  }
}
