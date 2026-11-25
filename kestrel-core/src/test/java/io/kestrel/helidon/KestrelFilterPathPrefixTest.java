package io.kestrel.helidon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.atomic.AtomicInteger;

import io.kestrel.FilterChain;
import io.kestrel.Kestrel;
import io.kestrel.KestrelFilter;
import io.kestrel.KestrelRequest;
import io.kestrel.KestrelResponse;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class KestrelFilterPathPrefixTest {

  @Test
  void pathPrefixFilterMatchesExactAndNestedPathsWithoutSiblingLeakage() {
    AtomicInteger hits = new AtomicInteger();
    KestrelFilter scoped =
        KestrelFilter.forPathPrefix(
            "/api/*",
            (req, res, chain) -> {
              hits.incrementAndGet();
              chain.next();
            });

    assertPathMatches(scoped, "/api", true, hits);
    assertPathMatches(scoped, "/api/items", true, hits);
    assertPathMatches(scoped, "/apiv2", false, hits);
    assertPathMatches(scoped, "/health", false, hits);

    AtomicInteger rootHits = new AtomicInteger();
    KestrelFilter rootScoped =
        KestrelFilter.forPathPrefix("/*", (req, res, chain) -> rootHits.incrementAndGet());
    assertPathMatches(rootScoped, "/anything", true, rootHits);

    AtomicInteger noLeadingSlashHits = new AtomicInteger();
    KestrelFilter noLeadingSlash =
        KestrelFilter.forPathPrefix(
            "admin/", (req, res, chain) -> noLeadingSlashHits.incrementAndGet());
    assertPathMatches(noLeadingSlash, "/admin/users", true, noLeadingSlashHits);

    assertThatThrownBy(() -> KestrelFilter.forPathPrefix("   ", (req, res, chain) -> chain.next()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("blank");
  }

  @Test
  void liveServerExposesRequestMetadataAndPathScopedFilter() throws Exception {
    Kestrel server =
        Kestrel.create()
            .port(0)
            .filter(
                "/api",
                (req, res, chain) -> {
                  res.header("X-Api-Filtered", "true");
                  chain.next();
                })
            .routes(
                r -> {
                  r.get(
                      "/api/echo",
                      (req, res) ->
                          res.ok(
                              req.method()
                                  + "|"
                                  + req.path()
                                  + "|"
                                  + req.header("X-Custom").orElse("missing")
                                  + "|"
                                  + req.cookie("session").orElse("none")
                                  + "|"
                                  + req.headers("X-Multi").size()
                                  + "|"
                                  + req.uri()));
                  r.get("/public", (req, res) -> res.ok("public"));
                })
            .start();

    try (HttpClient client = HttpClient.newHttpClient()) {
      HttpRequest apiReq =
          HttpRequest.newBuilder()
              .uri(URI.create("http://localhost:" + server.actualPort() + "/api/echo?v=1"))
              .header("X-Custom", "kestrel")
              .header("X-Multi", "a")
              .header("X-Multi", "b")
              .header("Cookie", "session=s-123")
              .GET()
              .build();
      HttpResponse<String> apiRes = client.send(apiReq, HttpResponse.BodyHandlers.ofString());
      assertThat(apiRes.statusCode()).isEqualTo(200);
      assertThat(apiRes.headers().firstValue("X-Api-Filtered")).hasValue("true");
      assertThat(apiRes.body())
          .startsWith("GET|/api/echo|kestrel|s-123|2|")
          .contains("/api/echo?v=1");

      HttpRequest publicReq =
          HttpRequest.newBuilder()
              .uri(URI.create("http://localhost:" + server.actualPort() + "/public"))
              .GET()
              .build();
      HttpResponse<String> publicRes = client.send(publicReq, HttpResponse.BodyHandlers.ofString());
      assertThat(publicRes.statusCode()).isEqualTo(200);
      assertThat(publicRes.headers().firstValue("X-Api-Filtered")).isEmpty();
      assertThat(publicRes.body()).isEqualTo("public");
    } finally {
      server.stop();
    }
  }

  private static void assertPathMatches(
      KestrelFilter filter, String path, boolean expectedHit, AtomicInteger hits) {
    int before = hits.get();
    KestrelRequest req = mock(KestrelRequest.class);
    when(req.path()).thenReturn(path);
    KestrelResponse res = mock(KestrelResponse.class);
    FilterChain chain = mock(FilterChain.class);
    filter.filter(req, res, chain);
    assertThat(hits.get() - before).isEqualTo(expectedHit ? 1 : 0);
  }
}
