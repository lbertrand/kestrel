package io.kestrel.httpclient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

import io.kestrel.Config;
import io.kestrel.Kestrel;
import io.kestrel.ProblemDetail;
import io.kestrel.TraceContext;
import io.kestrel.http.HttpHeaderNames;
import io.kestrel.media.MediaCodec;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class KestrelHttpClientTest {

  private static final MediaCodec<String> JSON_STRING_CODEC =
      new MediaCodec<>() {
        @Override
        public String contentType() {
          return "application/json";
        }

        @Override
        public String read(InputStream in) {
          try {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
          } catch (Exception e) {
            throw new IllegalStateException(e);
          }
        }

        @Override
        public void write(String value, OutputStream out) {
          try {
            out.write(("{\"msg\":\"" + value + "\"}").getBytes(StandardCharsets.UTF_8));
          } catch (Exception e) {
            throw new IllegalStateException(e);
          }
        }
      };

  @Test
  void supportsVerbsParamsHeadersBodyCodecsAndTracePropagation() throws Exception {
    Kestrel server =
        Kestrel.create()
            .port(0)
            .routes(
                r -> {
                  r.get(
                      "/items/{id}",
                      (req, res) ->
                          res.ok(
                              req.pathParam("id").orElse("")
                                  + "|"
                                  + req.queryParam("q").orElse("none")
                                  + "|"
                                  + req.header("X-Default").orElse("")
                                  + "|"
                                  + req.header("X-Req").orElse("")
                                  + "|"
                                  + req.traceId()));
                  r.post(
                      "/items",
                      (req, res) -> res.status(201).header("X-Echo", "yes").send(req.body()));
                  r.put("/items/{id}", (req, res) -> res.ok("put:" + req.body()));
                  r.patch("/items/{id}", (req, res) -> res.ok("patch:" + req.body()));
                  r.delete("/items/{id}", (req, res) -> res.noContent());
                  r.get("/missing", (req, res) -> res.notFound());
                  r.get(
                      "/problem",
                      (req, res) ->
                          res.problem(ProblemDetail.of(422, "Validation Error", "Invalid item")));
                  r.get("/fail", (req, res) -> res.status(500).send("boom"));
                })
            .start();

    HttpClientConfig config =
        KestrelHttpClient.builder()
            .baseUrl("http://127.0.0.1:" + server.actualPort() + "/")
            .connectTimeout(Duration.ofSeconds(2))
            .requestTimeout(Duration.ofSeconds(5))
            .defaultHeader("X-Default", "d1")
            .followRedirects(false)
            .build();

    try (KestrelHttpClient client = KestrelHttpClient.create(config)) {
      client.start();
      assertThat(client.baseUrl()).isEqualTo("http://127.0.0.1:" + server.actualPort());
      assertThat(client.config().followRedirects()).isFalse();

      TraceContext trace =
          TraceContext.fromTraceparent("00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01")
              .orElseThrow();
      String fetched =
          trace.call(
              () ->
                  client
                      .get("/items/{id}")
                      .pathParam("id", "a b")
                      .queryParam("q", "hello world")
                      .queryParam("ignored", null)
                      .header("X-Req", "r1")
                      .header("X-Ignored", null)
                      .timeout(Duration.ofSeconds(3))
                      .sendString());
      assertThat(fetched).isEqualTo("a b|hello world|d1|r1|4bf92f3577b34da6a3ce929d0e0e4736");

      String explicitTrace =
          trace.call(
              () ->
                  client
                      .get("/items/{id}")
                      .pathParam("id", "1")
                      .header(
                          HttpHeaderNames.TRACEPARENT,
                          "00-11111111111111111111111111111111-2222222222222222-01")
                      .sendString());
      assertThat(explicitTrace).endsWith("|11111111111111111111111111111111");

      HttpClientResponse<String> posted =
          client.post("/items").body("hi", JSON_STRING_CODEC).exchange(JSON_STRING_CODEC);
      assertThat(posted.isSuccessful()).isTrue();
      assertThat(posted.header("x-echo")).hasValue("yes");
      assertThat(posted.headers("X-Echo")).containsExactly("yes");
      assertThat(posted.headers()).containsKey("x-echo");
      assertThat(posted.body()).isEqualTo("{\"msg\":\"hi\"}");

      assertThat(client.put("/items/{id}").pathParam("id", 7).body("u").send(JSON_STRING_CODEC))
          .isEqualTo("put:u");
      assertThat(client.patch("/items/{id}").pathParam("id", 7).body("p").sendString())
          .isEqualTo("patch:p");
      client.delete("/items/{id}").pathParam("id", 7).send();

      assertThat(client.get("/missing").sendOptionalString()).isEmpty();
      assertThat(client.get("/missing").sendOptional(JSON_STRING_CODEC)).isEmpty();
      assertThat(client.get("/items/{id}").pathParam("id", 1).sendOptional(JSON_STRING_CODEC))
          .isPresent();

      HttpClientResponse<String> problemRes = client.get("/problem").exchange();
      assertThat(problemRes.status()).isEqualTo(422);
      assertThat(problemRes.isSuccessful()).isFalse();
      assertThat(problemRes.problemDetail()).isPresent();
      assertThat(problemRes.problemDetail().get().title()).isEqualTo("Validation Error");

      assertThatThrownBy(() -> client.get("/problem").send(JSON_STRING_CODEC))
          .isInstanceOf(HttpClientException.class)
          .satisfies(
              ex -> {
                HttpClientException hce = (HttpClientException) ex;
                assertThat(hce.status()).isEqualTo(422);
                assertThat(hce.isTransportError()).isFalse();
                assertThat(hce.problemDetail()).isPresent();
              });

      assertThatThrownBy(() -> client.get("/fail").sendString())
          .isInstanceOf(HttpClientException.class)
          .satisfies(
              ex -> {
                HttpClientException hce = (HttpClientException) ex;
                assertThat(hce.status()).isEqualTo(500);
                assertThat(hce.responseBody()).hasValue("boom");
              });

      assertThatThrownBy(
              () -> client.delete("/items/{id}").pathParam("id", 7).send(JSON_STRING_CODEC))
          .isInstanceOf(HttpClientException.class);
    } finally {
      server.stop();
    }
  }

  @Test
  void validatesConfigLifecycleAndTransportErrors() {
    Config cfg =
        Config.fromMap(
            Map.of(
                "svc.base-url", "https://example.org/",
                "svc.connect-timeout", "2s",
                "svc.request-timeout", "8s",
                "svc.propagate-trace-context", "false",
                "svc.follow-redirects", "false"));
    KestrelHttpClient fromCfg = KestrelHttpClient.fromConfig(cfg, "svc");
    assertThat(fromCfg.baseUrl()).isEqualTo("https://example.org");
    assertThat(fromCfg.config().connectTimeout()).isEqualTo(Duration.ofSeconds(2));
    assertThat(fromCfg.config().requestTimeout()).isEqualTo(Duration.ofSeconds(8));
    assertThat(fromCfg.config().propagateTraceContext()).isFalse();
    assertThat(fromCfg.config().followRedirects()).isFalse();
    fromCfg.stop(Duration.ofSeconds(1));
    assertThat(fromCfg.isClosed()).isTrue();
    assertThatThrownBy(fromCfg::start).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> fromCfg.get("/x")).isInstanceOf(IllegalStateException.class);

    try (KestrelHttpClient bare = KestrelHttpClient.create()) {
      assertThatThrownBy(() -> bare.get("/relative").sendString())
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("baseUrl");
      assertThatThrownBy(() -> bare.get("http://127.0.0.1:1/unreachable").sendString())
          .isInstanceOf(HttpClientException.class)
          .satisfies(ex -> assertThat(((HttpClientException) ex).isTransportError()).isTrue());
    }

    assertThatThrownBy(() -> KestrelHttpClient.builder().baseUrl("   ").build())
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> KestrelHttpClient.builder().connectTimeout(Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> KestrelHttpClient.builder().requestTimeout(Duration.ofSeconds(-1)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void coversOptionalStringBodyAndStatusBoundaries() {
    Kestrel server =
        Kestrel.create()
            .port(0)
            .routes(
                r -> {
                  r.get("/ok", (req, res) -> res.ok("hello"));
                  r.get("/missing", (req, res) -> res.status(404).send());
                  r.get("/boom", (req, res) -> res.status(500).send("fail"));
                  r.post(
                      "/echo",
                      (req, res) -> {
                        String tp = req.header(HttpHeaderNames.TRACEPARENT).orElse("none");
                        res.ok(req.body() + "|" + tp);
                      });
                })
            .start();

    try (KestrelHttpClient client =
        KestrelHttpClient.create(
            KestrelHttpClient.builder()
                .baseUrl("http://localhost:" + server.actualPort() + "///")
                .build())) {
      assertThat(client.baseUrl()).isEqualTo("http://localhost:" + server.actualPort());
      assertThat(client.get("/ok").sendOptionalString()).contains("hello");
      assertThat(client.get("/missing").sendOptionalString()).isEmpty();
      assertThatThrownBy(() -> client.get("/boom").sendOptionalString())
          .isInstanceOf(HttpClientException.class)
          .hasMessage("HTTP request failed with status 500")
          .satisfies(ex -> assertThat(((HttpClientException) ex).isTransportError()).isFalse());

      assertThat(client.post("/echo").body("ping").header("traceparent", "custom-tp").sendString())
          .isEqualTo("ping|custom-tp");
      assertThat(new HttpClientResponse<>(199, Map.of(), null, null).isSuccessful()).isFalse();
      assertThat(new HttpClientResponse<>(200, Map.of(), null, null).isSuccessful()).isTrue();
      assertThat(new HttpClientResponse<>(299, Map.of(), null, null).isSuccessful()).isTrue();
      assertThat(new HttpClientResponse<>(300, Map.of(), null, null).isSuccessful()).isFalse();
    } finally {
      server.stop();
    }
    KestrelHttpClient idempotent = KestrelHttpClient.create();
    idempotent.close();
    idempotent.close();
  }
}
