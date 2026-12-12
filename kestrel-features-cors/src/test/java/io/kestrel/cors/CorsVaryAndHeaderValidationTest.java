package io.kestrel.cors;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import io.kestrel.Kestrel;
import io.kestrel.http.CompressionFilter;
import io.kestrel.http.HttpHeaderNames;
import io.kestrel.testing.KestrelClient;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class CorsVaryAndHeaderValidationTest {

  @Test
  void emitsVaryOriginOnSameOriginAndDisallowedOriginsAndPreservesCompressionVary()
      throws Exception {
    var server =
        Kestrel.create()
            .port(0)
            .feature(Cors.allowOrigins("https://app.example.com").allowCredentials(true))
            .filter(CompressionFilter.builder().minResponseBytes(16).build())
            .routes(r -> r.get("/data", (req, res) -> res.ok("hello ".repeat(20))))
            .start();
    try {
      var client = new KestrelClient(server.actualPort());

      // Same-origin (no Origin header): Vary: Origin still present
      var sameOrigin = client.get("/data").exchange().expectStatus(200);
      assertThat(sameOrigin.header(HttpHeaderNames.VARY))
          .hasValueSatisfying(v -> assertThat(v).contains(HttpHeaderNames.ORIGIN));

      // Disallowed origin: Vary: Origin still present, no ACAO header
      var disallowed =
          client
              .get("/data")
              .header(HttpHeaderNames.ORIGIN, "https://evil.example.com")
              .exchange()
              .expectStatus(200)
              .expectNoHeader(HttpHeaderNames.ACCESS_CONTROL_ALLOW_ORIGIN);
      assertThat(disallowed.header(HttpHeaderNames.VARY))
          .hasValueSatisfying(v -> assertThat(v).contains(HttpHeaderNames.ORIGIN));

      // CompressionFilter preserves Vary: Origin alongside Accept-Encoding
      try (var jdkClient = HttpClient.newHttpClient()) {
        HttpResponse<byte[]> compressed =
            jdkClient.send(
                HttpRequest.newBuilder(
                        URI.create("http://localhost:" + server.actualPort() + "/data"))
                    .header(HttpHeaderNames.ORIGIN, "https://app.example.com")
                    .header(HttpHeaderNames.ACCEPT_ENCODING, "gzip")
                    .GET()
                    .build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertThat(compressed.statusCode()).isEqualTo(200);
        assertThat(compressed.headers().firstValue(HttpHeaderNames.CONTENT_ENCODING))
            .hasValue("gzip");
        List<String> varyValues = compressed.headers().allValues(HttpHeaderNames.VARY);
        assertThat(String.join(", ", varyValues))
            .contains(HttpHeaderNames.ORIGIN)
            .contains(HttpHeaderNames.ACCEPT_ENCODING);
      }
    } finally {
      server.stop();
    }
  }

  @Test
  void validatesTcharRequestHeadersAndOmitsWildcardAllowHeadersWithCredentials() {
    var server =
        Kestrel.create()
            .port(0)
            .feature(Cors.allowOrigins("https://app.example.com").allowCredentials(true))
            .routes(r -> r.get("/items", (req, res) -> res.ok("ok")))
            .start();
    try {
      var client = new KestrelClient(server.actualPort());

      // Invalid tchar (spaces / empty comma token / non-token chars) rejected with 403
      client
          .options("/items")
          .header(HttpHeaderNames.ORIGIN, "https://app.example.com")
          .header(HttpHeaderNames.ACCESS_CONTROL_REQUEST_METHOD, "GET")
          .header(HttpHeaderNames.ACCESS_CONTROL_REQUEST_HEADERS, "X-Good, bad header")
          .exchange()
          .expectStatus(403);
      client
          .options("/items")
          .header(HttpHeaderNames.ORIGIN, "https://app.example.com")
          .header(HttpHeaderNames.ACCESS_CONTROL_REQUEST_METHOD, "GET")
          .header(HttpHeaderNames.ACCESS_CONTROL_REQUEST_HEADERS, "X-Good, ")
          .exchange()
          .expectStatus(403);

      // allowCredentials(true) with default wildcard headers and no requested headers omits ACAH=*
      client
          .options("/items")
          .header(HttpHeaderNames.ORIGIN, "https://app.example.com")
          .header(HttpHeaderNames.ACCESS_CONTROL_REQUEST_METHOD, "GET")
          .exchange()
          .expectStatus(204)
          .expectHeader(HttpHeaderNames.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true")
          .expectNoHeader(HttpHeaderNames.ACCESS_CONTROL_ALLOW_HEADERS);

      // When valid headers are requested, echoes validated tokens
      client
          .options("/items")
          .header(HttpHeaderNames.ORIGIN, "https://app.example.com")
          .header(HttpHeaderNames.ACCESS_CONTROL_REQUEST_METHOD, "GET")
          .header(HttpHeaderNames.ACCESS_CONTROL_REQUEST_HEADERS, "X-One, X-Two")
          .exchange()
          .expectStatus(204)
          .expectHeader(HttpHeaderNames.ACCESS_CONTROL_ALLOW_HEADERS, "X-One, X-Two");
    } finally {
      server.stop();
    }
  }
}
