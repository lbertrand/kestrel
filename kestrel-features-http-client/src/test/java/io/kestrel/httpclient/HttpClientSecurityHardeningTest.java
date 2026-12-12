package io.kestrel.httpclient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.atomic.AtomicReference;

import io.kestrel.Kestrel;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class HttpClientSecurityHardeningTest {

  @Test
  void redirectsDisabledByDefaultAndCrossOriginStripsSensitiveHeaders() {
    AtomicReference<String> targetAuth = new AtomicReference<>();
    AtomicReference<String> targetCookie = new AtomicReference<>();

    Kestrel targetServer =
        Kestrel.create()
            .port(0)
            .routes(
                r ->
                    r.get(
                        "/final",
                        (req, res) -> {
                          targetAuth.set(req.header("Authorization").orElse(null));
                          targetCookie.set(req.header("Cookie").orElse(null));
                          res.ok("reached");
                        }))
            .start();

    Kestrel redirectServer =
        Kestrel.create()
            .port(0)
            .routes(
                r ->
                    r.get(
                        "/bounce",
                        (req, res) -> {
                          res.status(302)
                              .header(
                                  "Location",
                                  "http://localhost:" + targetServer.actualPort() + "/final")
                              .send();
                        }))
            .start();

    try (KestrelHttpClient defaultClient = KestrelHttpClient.create();
        KestrelHttpClient redirectingClient =
            KestrelHttpClient.create(
                KestrelHttpClient.builder()
                    .followRedirects(true)
                    .defaultHeader("Authorization", "Bearer default")
                    .build())) {

      HttpClientResponse<String> noRedirect =
          defaultClient
              .get("http://localhost:" + redirectServer.actualPort() + "/bounce")
              .exchange();
      assertThat(noRedirect.status()).isEqualTo(302);
      assertThat(targetAuth.get()).isNull();

      HttpClientResponse<String> followed =
          redirectingClient
              .get("http://localhost:" + redirectServer.actualPort() + "/bounce")
              .header("authorization", "Bearer overridden")
              .header("Cookie", "session=secret")
              .header("X-Trace-Keep", "yes")
              .exchange();
      assertThat(followed.status()).isEqualTo(200);
      assertThat(followed.body()).isEqualTo("reached");
      assertThat(targetAuth.get()).isNull();
      assertThat(targetCookie.get()).isNull();
    } finally {
      redirectServer.stop();
      targetServer.stop();
    }
  }

  @Test
  void enforcesMaxResponseBodyBytesPathParamSafetyAndBaseUrlPinning() {
    Kestrel server =
        Kestrel.create()
            .port(0)
            .routes(r -> r.get("/large", (req, res) -> res.ok("x".repeat(128))))
            .start();
    try (KestrelHttpClient client =
        KestrelHttpClient.create(
            KestrelHttpClient.builder()
                .baseUrl("http://localhost:" + server.actualPort())
                .maxResponseBodyBytes(32)
                .build())) {

      HttpClientConfig cfg =
          KestrelHttpClient.builder()
              .baseUrl("http://localhost:" + server.actualPort())
              .maxResponseBodyBytes(32)
              .maxRedirects(1)
              .followRedirects(true)
              .build();
      assertThat(cfg.maxResponseBodyBytes()).isEqualTo(32);
      assertThat(cfg.maxRedirects()).isEqualTo(1);
      assertThat(cfg.followRedirects()).isTrue();
      assertThatThrownBy(() -> KestrelHttpClient.builder().maxResponseBodyBytes(0))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> KestrelHttpClient.builder().maxRedirects(0))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> client.get("/large").exchange())
          .isInstanceOf(HttpClientException.class)
          .hasMessageContaining("exceeds maximum size");

      assertThatThrownBy(() -> client.get("/users/{id}").pathParam("id", ".."))
          .isInstanceOf(IllegalArgumentException.class);

      assertThatThrownBy(() -> client.get("http://evil.example/steal").exchange())
          .isInstanceOf(IllegalArgumentException.class);
    } finally {
      server.stop();
    }
  }

  @Test
  void enforcesMaxRedirectsLimitAndPreservesSameOriginAuth() {
    Kestrel server =
        Kestrel.create()
            .port(0)
            .routes(
                r -> {
                  r.post(
                      "/submit", (req, res) -> res.status(303).header("Location", "/done").send());
                  r.get(
                      "/done", (req, res) -> res.ok(req.header("Authorization").orElse("missing")));
                  r.get("/loop", (req, res) -> res.status(302).header("Location", "/loop").send());
                })
            .start();

    try (KestrelHttpClient client =
        KestrelHttpClient.create(
            KestrelHttpClient.builder()
                .baseUrl("http://localhost:" + server.actualPort())
                .followRedirects(true)
                .maxRedirects(2)
                .build())) {
      HttpClientResponse<String> ok =
          client.post("/submit").header("Authorization", "Bearer same").body("x").exchange();
      assertThat(ok.status()).isEqualTo(200);
      assertThat(ok.body()).isEqualTo("Bearer same");

      assertThatThrownBy(() -> client.get("/loop").exchange())
          .isInstanceOf(HttpClientException.class)
          .hasMessageContaining("maximum redirect hops");
    } finally {
      server.stop();
    }
  }

  @Test
  void doesNotRetryDeterministicGuardrailFailuresAndHandles303HeadAndBadLocation() {
    var attempts = new java.util.concurrent.atomic.AtomicInteger();
    Kestrel server =
        Kestrel.create()
            .port(0)
            .routes(
                r -> {
                  r.get(
                      "/huge",
                      (req, res) -> {
                        attempts.incrementAndGet();
                        res.ok("0123456789abcdef");
                      });
                  r.get(
                      "/bad-loc",
                      (req, res) -> res.status(302).header("Location", "http://[::1").send());
                  r.post(
                      "/post303",
                      (req, res) -> res.status(303).header("Location", "/get-target").send());
                  r.get(
                      "/get-target",
                      (req, res) ->
                          res.status(req.header("Content-Type").isEmpty() ? 204 : 400).send());
                  r.put(
                      "/put307",
                      (req, res) -> res.status(307).header("Location", "/put-target").send());
                  r.put("/put-target", (req, res) -> res.status(204).send());
                })
            .start();

    try (KestrelHttpClient client =
        KestrelHttpClient.create(
            KestrelHttpClient.builder()
                .baseUrl("http://localhost:" + server.actualPort())
                .retryPolicy(
                    RetryPolicy.builder()
                        .maxAttempts(3)
                        .initialBackoff(java.time.Duration.ofMillis(1))
                        .build())
                .maxResponseBodyBytes(8)
                .followRedirects(true)
                .build())) {
      assertThatThrownBy(() -> client.get("/huge").exchange())
          .isInstanceOf(HttpClientException.class)
          .hasMessageContaining("maximum size");
      assertThat(attempts.get()).isEqualTo(1);

      assertThatThrownBy(() -> client.get("/bad-loc").exchange())
          .isInstanceOf(HttpClientException.class);

      HttpClientResponse<String> postResp =
          client
              .post("/post303")
              .header("Content-Type", "application/json")
              .body("{\"a\":1}")
              .exchange();
      assertThat(postResp.status()).isEqualTo(204);

      HttpClientResponse<String> putResp = client.put("/put307").body("hello").exchange();
      assertThat(putResp.status()).isEqualTo(204);
    } finally {
      server.stop();
    }
  }
}
