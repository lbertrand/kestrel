package io.kestrel.cors;

import java.time.Duration;

import io.kestrel.HttpMethod;
import io.kestrel.Kestrel;
import io.kestrel.http.HttpHeaderNames;
import io.kestrel.testing.KestrelClient;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class CorsIntegrationTest {

  private Kestrel server;

  @AfterEach
  void tearDown() {
    if (server != null) {
      server.stop();
    }
  }

  @Test
  void permissiveCorsHandlesActualAndPreflightRequests() {
    server =
        Kestrel.create()
            .port(0)
            .feature(Cors.permissive())
            .routes(r -> r.get("/hello", (req, res) -> res.ok("hello")))
            .start();
    var client = new KestrelClient(server.actualPort());

    client
        .get("/hello")
        .header(HttpHeaderNames.ORIGIN, "https://any.example.com")
        .exchange()
        .expectStatus(200)
        .expectHeader(HttpHeaderNames.ACCESS_CONTROL_ALLOW_ORIGIN, "*")
        .expectNoHeader(HttpHeaderNames.ACCESS_CONTROL_ALLOW_CREDENTIALS)
        .expectNoHeader(HttpHeaderNames.VARY)
        .expectBody()
        .isEqualTo("hello");

    client
        .options("/hello")
        .header(HttpHeaderNames.ORIGIN, "https://any.example.com")
        .header(HttpHeaderNames.ACCESS_CONTROL_REQUEST_METHOD, "GET")
        .header(HttpHeaderNames.ACCESS_CONTROL_REQUEST_HEADERS, "X-Trace-Id, Content-Type")
        .exchange()
        .expectStatus(204)
        .expectHeader(HttpHeaderNames.ACCESS_CONTROL_ALLOW_ORIGIN, "*")
        .expectHeader(HttpHeaderNames.ACCESS_CONTROL_ALLOW_HEADERS, "X-Trace-Id, Content-Type");

    client
        .options("/hello")
        .header(HttpHeaderNames.ORIGIN, "https://any.example.com")
        .header(HttpHeaderNames.ACCESS_CONTROL_REQUEST_METHOD, "GET")
        .exchange()
        .expectStatus(204)
        .expectHeader(HttpHeaderNames.ACCESS_CONTROL_ALLOW_HEADERS, "*");
  }

  @Test
  void strictCorsEnforcesOriginsMethodsHeadersAndCredentials() {
    server =
        Kestrel.create()
            .port(0)
            .feature(
                Cors.allowOrigins("https://app.example.com")
                    .allowMethods(HttpMethod.GET, HttpMethod.POST)
                    .allowHeaders("Content-Type", "Authorization")
                    .exposeHeaders("X-Job-ID")
                    .allowCredentials(true)
                    .maxAge(Duration.ofHours(1)))
            .routes(r -> r.get("/items", (req, res) -> res.ok("items")))
            .start();
    var client = new KestrelClient(server.actualPort());

    // Allowed origin actual GET
    client
        .get("/items")
        .header(HttpHeaderNames.ORIGIN, "https://app.example.com")
        .exchange()
        .expectStatus(200)
        .expectHeader(HttpHeaderNames.ACCESS_CONTROL_ALLOW_ORIGIN, "https://app.example.com")
        .expectHeader(HttpHeaderNames.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true")
        .expectHeader(HttpHeaderNames.ACCESS_CONTROL_EXPOSE_HEADERS, "X-Job-ID")
        .expectHeader(HttpHeaderNames.VARY, HttpHeaderNames.ORIGIN);

    // Allowed origin preflight (case-insensitive request header matching)
    client
        .options("/items")
        .header(HttpHeaderNames.ORIGIN, "https://app.example.com")
        .header(HttpHeaderNames.ACCESS_CONTROL_REQUEST_METHOD, "POST")
        .header(HttpHeaderNames.ACCESS_CONTROL_REQUEST_HEADERS, "content-type, authorization")
        .exchange()
        .expectStatus(204)
        .expectHeader(HttpHeaderNames.ACCESS_CONTROL_ALLOW_ORIGIN, "https://app.example.com")
        .expectHeader(HttpHeaderNames.ACCESS_CONTROL_ALLOW_METHODS, "GET, POST")
        .expectHeader(HttpHeaderNames.ACCESS_CONTROL_ALLOW_HEADERS, "Content-Type, Authorization")
        .expectHeader(HttpHeaderNames.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true")
        .expectHeader(HttpHeaderNames.ACCESS_CONTROL_MAX_AGE, "3600");

    // Disallowed origin actual GET -> 200 without CORS headers
    client
        .get("/items")
        .header(HttpHeaderNames.ORIGIN, "https://evil.example.com")
        .exchange()
        .expectStatus(200)
        .expectNoHeader(HttpHeaderNames.ACCESS_CONTROL_ALLOW_ORIGIN);

    // Disallowed origin preflight -> 403
    client
        .options("/items")
        .header(HttpHeaderNames.ORIGIN, "https://evil.example.com")
        .header(HttpHeaderNames.ACCESS_CONTROL_REQUEST_METHOD, "GET")
        .exchange()
        .expectStatus(403)
        .expectNoHeader(HttpHeaderNames.ACCESS_CONTROL_ALLOW_ORIGIN);

    // Disallowed preflight method -> 403
    client
        .options("/items")
        .header(HttpHeaderNames.ORIGIN, "https://app.example.com")
        .header(HttpHeaderNames.ACCESS_CONTROL_REQUEST_METHOD, "DELETE")
        .exchange()
        .expectStatus(403);

    // Disallowed preflight header -> 403
    client
        .options("/items")
        .header(HttpHeaderNames.ORIGIN, "https://app.example.com")
        .header(HttpHeaderNames.ACCESS_CONTROL_REQUEST_METHOD, "GET")
        .header(HttpHeaderNames.ACCESS_CONTROL_REQUEST_HEADERS, "X-Forbidden")
        .exchange()
        .expectStatus(403);

    // Request without Origin passes through with no CORS headers
    client
        .get("/items")
        .exchange()
        .expectStatus(200)
        .expectNoHeader(HttpHeaderNames.ACCESS_CONTROL_ALLOW_ORIGIN);

    // OPTIONS without Access-Control-Request-Method is not treated as preflight
    client
        .options("/items")
        .header(HttpHeaderNames.ORIGIN, "https://app.example.com")
        .exchange()
        .expectStatus(404);
  }
}
