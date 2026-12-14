package io.kestrel.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

import io.kestrel.Kestrel;

import org.junit.jupiter.api.Test;

class CompressionAndConditionalGetTest {

  @Test
  void compressionFilterNegotiatesGzipDeflateThresholdAndSkipsSse() throws Exception {
    String largeJson = "{\"message\":\"" + "a".repeat(2048) + "\"}";
    String smallJson = "{\"ok\":true}";

    Kestrel app =
        Kestrel.create()
            .port(0)
            .filter(
                CompressionFilter.builder()
                    .minResponseBytes(100)
                    .compressibleTypes(Set.of("application/json"))
                    .build())
            .routes(
                router ->
                    router
                        .get(
                            "/large",
                            (req, res) -> {
                              res.header("Content-Type", "application/json");
                              res.ok(largeJson);
                            })
                        .get(
                            "/small",
                            (req, res) -> {
                              res.header("Content-Type", "application/json");
                              res.ok(smallJson);
                            })
                        .get(
                            "/binary",
                            (req, res) -> {
                              res.header("Content-Type", "application/octet-stream");
                              res.ok("x".repeat(500));
                            })
                        .get(
                            "/preencoded",
                            (req, res) -> {
                              res.header("Content-Type", "application/json");
                              res.header("Content-Encoding", "br");
                              res.ok(largeJson);
                            })
                        .get("/empty", (req, res) -> res.noContent())
                        .get(
                            "/events",
                            (req, res) ->
                                res.sse(
                                    emitter -> {
                                      emitter.send(SseEvent.of("msg", "hi"));
                                    })))
            .build();

    app.start();
    try (HttpClient client = HttpClient.newHttpClient()) {
      String base = "http://localhost:" + app.actualPort();

      // gzip negotiated
      HttpResponse<byte[]> gzipRes =
          client.send(
              HttpRequest.newBuilder(URI.create(base + "/large"))
                  .header("Accept-Encoding", "deflate;q=0.5, gzip;q=1.0")
                  .GET()
                  .build(),
              HttpResponse.BodyHandlers.ofByteArray());
      assertThat(gzipRes.statusCode()).isEqualTo(200);
      assertThat(gzipRes.headers().firstValue("Content-Encoding")).contains("gzip");
      assertThat(gzipRes.headers().firstValue("Vary")).contains("Accept-Encoding");
      assertThat(gunzip(gzipRes.body())).isEqualTo(largeJson);

      // deflate negotiated when gzip q=0
      HttpResponse<byte[]> deflateRes =
          client.send(
              HttpRequest.newBuilder(URI.create(base + "/large"))
                  .header("Accept-Encoding", "gzip;q=0, deflate;q=0.8")
                  .GET()
                  .build(),
              HttpResponse.BodyHandlers.ofByteArray());
      assertThat(deflateRes.statusCode()).isEqualTo(200);
      assertThat(deflateRes.headers().firstValue("Content-Encoding")).contains("deflate");
      assertThat(inflate(deflateRes.body())).isEqualTo(largeJson);

      // below threshold -> uncompressed
      HttpResponse<String> smallRes =
          client.send(
              HttpRequest.newBuilder(URI.create(base + "/small"))
                  .header("Accept-Encoding", "gzip")
                  .GET()
                  .build(),
              HttpResponse.BodyHandlers.ofString());
      assertThat(smallRes.headers().firstValue("Content-Encoding")).isEmpty();
      assertThat(smallRes.body()).isEqualTo(smallJson);

      // non-compressible MIME -> uncompressed
      HttpResponse<String> binRes =
          client.send(
              HttpRequest.newBuilder(URI.create(base + "/binary"))
                  .header("Accept-Encoding", "gzip")
                  .GET()
                  .build(),
              HttpResponse.BodyHandlers.ofString());
      assertThat(binRes.headers().firstValue("Content-Encoding")).isEmpty();

      // already Content-Encoding -> skipped
      HttpResponse<String> preRes =
          client.send(
              HttpRequest.newBuilder(URI.create(base + "/preencoded"))
                  .header("Accept-Encoding", "gzip")
                  .GET()
                  .build(),
              HttpResponse.BodyHandlers.ofString());
      assertThat(preRes.headers().firstValue("Content-Encoding")).contains("br");

      // 204 -> skipped
      HttpResponse<String> emptyRes =
          client.send(
              HttpRequest.newBuilder(URI.create(base + "/empty"))
                  .header("Accept-Encoding", "gzip")
                  .GET()
                  .build(),
              HttpResponse.BodyHandlers.ofString());
      assertThat(emptyRes.statusCode()).isEqualTo(204);

      // SSE -> pass-through
      HttpResponse<String> sseRes =
          client.send(
              HttpRequest.newBuilder(URI.create(base + "/events"))
                  .header("Accept-Encoding", "gzip")
                  .GET()
                  .build(),
              HttpResponse.BodyHandlers.ofString());
      assertThat(sseRes.statusCode()).isEqualTo(200);
      assertThat(sseRes.headers().firstValue("Content-Encoding")).isEmpty();
      assertThat(sseRes.body()).contains("data: hi");
    } finally {
      app.stop();
    }
  }

  @Test
  void conditionalGetFilterComputesEtagAndReturns304OnIfNoneMatch() throws Exception {
    Kestrel app =
        Kestrel.create()
            .port(0)
            .filter(CompressionFilter.defaults())
            .filter(
                ConditionalGetFilter.builder()
                    .forRoute("GET", "/items/{id}")
                    .cacheControl(CacheControl.publicMaxAge(Duration.ofMinutes(5)))
                    .etag(true)
                    .build())
            .routes(
                router ->
                    router
                        .get(
                            "/items/{id}",
                            (req, res) -> res.ok("item:" + req.pathParam("id").orElse("0")))
                        .post("/items/{id}", (req, res) -> res.ok("updated")))
            .build();

    app.start();
    try (HttpClient client = HttpClient.newHttpClient()) {
      String base = "http://localhost:" + app.actualPort();

      HttpResponse<String> first =
          client.send(
              HttpRequest.newBuilder(URI.create(base + "/items/42")).GET().build(),
              HttpResponse.BodyHandlers.ofString());
      assertThat(first.statusCode()).isEqualTo(200);
      assertThat(first.body()).isEqualTo("item:42");
      String etag = first.headers().firstValue("ETag").orElseThrow();
      assertThat(first.headers().firstValue("Cache-Control")).contains("public, max-age=300");

      HttpResponse<String> notModified =
          client.send(
              HttpRequest.newBuilder(URI.create(base + "/items/42"))
                  .header("If-None-Match", etag)
                  .GET()
                  .build(),
              HttpResponse.BodyHandlers.ofString());
      assertThat(notModified.statusCode()).isEqualTo(304);
      assertThat(notModified.body()).isEmpty();
      assertThat(notModified.headers().firstValue("ETag")).contains(etag);

      HttpResponse<String> mismatch =
          client.send(
              HttpRequest.newBuilder(URI.create(base + "/items/42"))
                  .header("If-None-Match", "\"stale\"")
                  .GET()
                  .build(),
              HttpResponse.BodyHandlers.ofString());
      assertThat(mismatch.statusCode()).isEqualTo(200);
      assertThat(mismatch.body()).isEqualTo("item:42");

      HttpResponse<String> post =
          client.send(
              HttpRequest.newBuilder(URI.create(base + "/items/42"))
                  .POST(HttpRequest.BodyPublishers.noBody())
                  .build(),
              HttpResponse.BodyHandlers.ofString());
      assertThat(post.statusCode()).isEqualTo(200);
      assertThat(post.headers().firstValue("ETag")).isEmpty();
    } finally {
      app.stop();
    }
  }

  @Test
  void validatesBuilderInputsAndRoutePathMatcher() {
    assertThatThrownBy(() -> CompressionFilter.builder().minResponseBytes(-1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> CompressionFilter.builder().forRoute(" ", "/x"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> CompressionFilter.builder().forPathPrefix(" "))
        .isInstanceOf(IllegalArgumentException.class);

    assertThat(RoutePathMatcher.matchesPrefix("/api", "/api")).isTrue();
    assertThat(RoutePathMatcher.matchesPrefix("/api", "/api/users")).isTrue();
    assertThat(RoutePathMatcher.matchesPrefix("/api", "/apiv2")).isFalse();
    assertThat(RoutePathMatcher.matchesPrefix("/", "/anything")).isTrue();
    assertThat(
            RoutePathMatcher.matchesSegments(
                RoutePathMatcher.splitSegments("/users/{id}"), "/users/10"))
        .isTrue();
    assertThat(
            RoutePathMatcher.matchesSegments(
                RoutePathMatcher.splitSegments("/users/{id}"), "/orders/10"))
        .isFalse();
  }

  @Test
  void conditionalGetFilterForwardsSendByteArrayWithCacheControl() throws Exception {
    io.kestrel.Kestrel app =
        io.kestrel.Kestrel.create()
            .port(0)
            .filter(
                ConditionalGetFilter.builder()
                    .etag(false)
                    .cacheControl(CacheControl.builder().maxAge(Duration.ofSeconds(60)).build())
                    .build())
            .routes(
                r ->
                    r.get(
                        "/bytes",
                        (req, res) ->
                            res.status(200)
                                .header("Content-Type", "text/plain")
                                .send("xxokyy".getBytes(StandardCharsets.UTF_8), 2, 2)))
            .start();
    try (HttpClient client = HttpClient.newHttpClient()) {
      HttpResponse<String> res =
          client.send(
              HttpRequest.newBuilder(URI.create("http://localhost:" + app.actualPort() + "/bytes"))
                  .GET()
                  .build(),
              HttpResponse.BodyHandlers.ofString());
      assertThat(res.statusCode()).isEqualTo(200);
      assertThat(res.body()).isEqualTo("ok");
      assertThat(res.headers().firstValue("Cache-Control")).hasValue("max-age=60");
    } finally {
      app.stop();
    }
  }

  private static String gunzip(byte[] compressed) throws IOException {
    try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(compressed));
        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      gzip.transferTo(out);
      return out.toString(StandardCharsets.UTF_8);
    }
  }

  private static String inflate(byte[] compressed) throws IOException {
    try (InflaterInputStream inf = new InflaterInputStream(new ByteArrayInputStream(compressed));
        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      inf.transferTo(out);
      return out.toString(StandardCharsets.UTF_8);
    }
  }
}
