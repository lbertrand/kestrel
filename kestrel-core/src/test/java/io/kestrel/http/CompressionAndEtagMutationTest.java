package io.kestrel.http;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import io.kestrel.FilterChain;
import io.kestrel.KestrelRequest;
import io.kestrel.KestrelResponse;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class CompressionAndEtagMutationTest {

  @Test
  void compressionFilterNegotiatesQualityValuesWeakensEtagAndHonorsNoTransform() {
    CompressionFilter filter = CompressionFilter.builder().minResponseBytes(10).build();
    String payload = "0123456789abcdef";

    // gzip;q=0, deflate;q=0.5 -> selects deflate and weakens strong ETag
    CapturingResponse resDeflate = CapturingResponse.buffering();
    filter.filter(
        req("GET", "/a", List.of("gzip;q=0, deflate;q=0.5")),
        resDeflate,
        chain(
            r -> {
              r.header(HttpHeaderNames.CONTENT_TYPE, "application/json");
              r.header(HttpHeaderNames.ETAG, "\"abc\"");
              r.send(payload);
            }));
    assertThat(resDeflate.capturedHeaders())
        .containsEntry(HttpHeaderNames.CONTENT_ENCODING, "deflate")
        .containsEntry(HttpHeaderNames.ETAG, "W/\"abc\"");

    // no-transform skips compression
    CapturingResponse noTransform = CapturingResponse.buffering();
    filter.filter(
        req("GET", "/a", List.of("gzip")),
        noTransform,
        chain(
            r -> {
              r.header(HttpHeaderNames.CONTENT_TYPE, "text/plain");
              r.header(HttpHeaderNames.CACHE_CONTROL, "public, no-transform");
              r.send(payload);
            }));
    assertThat(noTransform.capturedHeaders()).doesNotContainKey(HttpHeaderNames.CONTENT_ENCODING);

    // non-compressible MIME and SSE skipped; exact minResponseBytes (10) compressed vs 9 skipped
    CapturingResponse img = CapturingResponse.buffering();
    filter.filter(
        req("GET", "/a", List.of("gzip")),
        img,
        chain(
            r -> {
              r.header(HttpHeaderNames.CONTENT_TYPE, "image/png");
              r.send(payload);
            }));
    assertThat(img.capturedHeaders()).doesNotContainKey(HttpHeaderNames.CONTENT_ENCODING);

    CapturingResponse exact10 = CapturingResponse.buffering();
    filter.filter(
        req("GET", "/a", List.of("deflate;q=0.8, gzip;q=0.8")),
        exact10,
        chain(
            r -> {
              r.header(HttpHeaderNames.CONTENT_TYPE, "text/plain; charset=utf-8");
              r.send("0123456789");
            }));
    assertThat(exact10.capturedHeaders()).containsEntry(HttpHeaderNames.CONTENT_ENCODING, "gzip");

    CapturingResponse under9 = CapturingResponse.buffering();
    filter.filter(
        req("GET", "/a", List.of("gzip")),
        under9,
        chain(
            r -> {
              r.header(HttpHeaderNames.CONTENT_TYPE, "text/plain");
              r.send("012345678");
            }));
    assertThat(under9.capturedHeaders()).doesNotContainKey(HttpHeaderNames.CONTENT_ENCODING);
  }

  @Test
  void etagCoversHashingEqualityTryParseCharBoundsAndMatching() {
    Etag e1 = Etag.fromBytes("hello".getBytes(StandardCharsets.UTF_8));
    Etag e2 = Etag.fromBytes("hellp".getBytes(StandardCharsets.UTF_8));
    assertThat(e1).isNotEqualTo(e2);
    assertThat(e1.toString()).isEqualTo(e1.value());
    assertThat(e1.hashCode()).isEqualTo(e1.value().hashCode());

    assertThat(Etag.tryParse("\"!\"")).isNotNull();
    assertThat(Etag.tryParse("\"#~\u0080\"")).isNotNull();
    assertThat(Etag.tryParse("\"a b\"")).isNull();
    assertThat(Etag.tryParse("\"a\u007Fb\"")).isNull();

    Etag tag = Etag.strong("abc");
    assertThat(tag.matchesIfNoneMatch("*")).isTrue();
    assertThat(tag.matchesIfNoneMatch("W/\"abc\"")).isTrue();
    assertThat(tag.matchesIfNoneMatch(" , \"abc\" ")).isTrue();
    assertThat(tag.matchesIfNoneMatch("   ")).isFalse();
    assertThat(tag.matchesIfNoneMatch("W/\"xyz\"")).isFalse();
    assertThat(Etag.tryParse("\"\"")).isNull();
    assertThat(tag.matchesIfNoneMatch("\"zzz\", W/\"abc\"")).isTrue();
    assertThat(tag.matchesIfNoneMatch("\"a,b\", \"zzz\"")).isFalse();
  }

  @Test
  void compressionScopePreEncodedSseAndHeadConditionalGetWork() {
    var prefixFilter =
        CompressionFilter.builder().forPathPrefix("/api").minResponseBytes(4).build();
    CapturingResponse apiRes = CapturingResponse.buffering();
    prefixFilter.filter(
        req("GET", "/api/items", List.of("gzip")),
        apiRes,
        chain(
            r -> {
              r.header(HttpHeaderNames.CONTENT_TYPE, "text/plain");
              r.send("12345");
            }));
    assertThat(apiRes.capturedHeaders()).containsEntry(HttpHeaderNames.CONTENT_ENCODING, "gzip");

    CapturingResponse otherRes = CapturingResponse.buffering();
    prefixFilter.filter(
        req("GET", "/other", List.of("gzip")),
        otherRes,
        chain(
            r -> {
              r.header(HttpHeaderNames.CONTENT_TYPE, "text/plain");
              r.send("12345");
            }));
    assertThat(otherRes.capturedHeaders()).doesNotContainKey(HttpHeaderNames.CONTENT_ENCODING);

    CapturingResponse preEncoded = CapturingResponse.buffering();
    prefixFilter.filter(
        req("GET", "/api/br", List.of("gzip")),
        preEncoded,
        chain(
            r -> {
              r.header(HttpHeaderNames.CONTENT_ENCODING, "br");
              r.header(HttpHeaderNames.CONTENT_TYPE, "text/plain");
              r.send("12345");
            }));
    assertThat(preEncoded.capturedHeaders()).containsEntry(HttpHeaderNames.CONTENT_ENCODING, "br");

    CapturingResponse sseRes = CapturingResponse.buffering();
    prefixFilter.filter(
        req("GET", "/api/sse", List.of("gzip")),
        sseRes,
        chain(
            r -> {
              r.header(HttpHeaderNames.CONTENT_TYPE, "text/event-stream");
              r.send("data: 12345\n\n");
            }));
    assertThat(sseRes.capturedHeaders()).doesNotContainKey(HttpHeaderNames.CONTENT_ENCODING);
  }

  @Test
  void conditionalGetHandlesHeadRequests() {
    CapturingResponse headRes = CapturingResponse.buffering();
    ConditionalGetFilter.builder()
        .maxCaptureBytes(10)
        .build()
        .filter(
            req("HEAD", "/a", List.of()),
            headRes,
            chain(r -> r.header(HttpHeaderNames.ETAG, "\"h\"").send("ok")));
    assertThat(headRes.capturedHeaders()).containsKey(HttpHeaderNames.ETAG);
  }

  @Test
  void conditionalGetWithoutEtagSupportsStatusAndMediaWriterWithCacheControl() {
    var filter =
        ConditionalGetFilter.builder()
            .etag(false)
            .cacheControl(CacheControl.builder().maxAge(java.time.Duration.ofSeconds(30)).build())
            .build();
    CapturingResponse textRes = CapturingResponse.buffering();
    filter.filter(
        req("GET", "/text", List.of()),
        textRes,
        chain(
            r -> {
              r.status(201);
              assertThat(r.statusCode()).isEqualTo(201);
              r.send("text");
            }));
    assertThat(textRes.statusCode()).isEqualTo(201);
    assertThat(textRes.capturedHeaders())
        .containsEntry(HttpHeaderNames.CACHE_CONTROL, "max-age=30");

    CapturingResponse writerRes = CapturingResponse.buffering();
    io.kestrel.media.MediaWriter<String> writer =
        new io.kestrel.media.MediaWriter<>() {
          @Override
          public String contentType() {
            return "text/plain";
          }

          @Override
          public void write(String value, java.io.OutputStream out) {
            try {
              out.write(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            } catch (java.io.IOException e) {
              throw new java.io.UncheckedIOException(e);
            }
          }
        };
    filter.filter(req("GET", "/writer", List.of()), writerRes, chain(r -> r.send("v", writer)));
    assertThat(writerRes.capturedHeaders())
        .containsEntry(HttpHeaderNames.CACHE_CONTROL, "max-age=30");
  }

  @Test
  void compressionFilterParsesAcceptEncodingQualityParametersStrictly() {
    var filter = CompressionFilter.builder().minResponseBytes(4).build();
    for (String header : List.of("gzip;q=abc", "gzip;q=1.5", "gzip;q=-0.1", "*;q=0.5")) {
      CapturingResponse res = CapturingResponse.buffering();
      filter.filter(
          req("GET", "/q", List.of(header)),
          res,
          chain(
              r -> {
                r.header(HttpHeaderNames.CONTENT_TYPE, "text/plain");
                r.send("12345");
              }));
      assertThat(res.capturedHeaders()).doesNotContainKey(HttpHeaderNames.CONTENT_ENCODING);
    }
    for (String header : List.of("gzip;q=0.1234", "gzip;foo=bar;q=0.5")) {
      CapturingResponse res = CapturingResponse.buffering();
      filter.filter(
          req("GET", "/q", List.of(header)),
          res,
          chain(
              r -> {
                r.header(HttpHeaderNames.CONTENT_TYPE, "text/plain");
                r.send("12345");
              }));
      assertThat(res.capturedHeaders()).containsEntry(HttpHeaderNames.CONTENT_ENCODING, "gzip");
    }
  }

  private static FilterChain chain(Consumer<KestrelResponse> handler) {
    return new FilterChain() {
      @Override
      public void next() {}

      @Override
      public void next(KestrelRequest request, KestrelResponse response) {
        handler.accept(response);
      }
    };
  }

  private static KestrelRequest req(String method, String path, List<String> acceptEncoding) {
    return (KestrelRequest)
        java.lang.reflect.Proxy.newProxyInstance(
            KestrelRequest.class.getClassLoader(),
            new Class<?>[] {KestrelRequest.class},
            (p, m, a) ->
                switch (m.getName()) {
                  case "method" -> method;
                  case "path", "uri" -> path;
                  case "headers" ->
                      a != null && a.length == 1 && HttpHeaderNames.ACCEPT_ENCODING.equals(a[0])
                          ? acceptEncoding
                          : List.of();
                  case "header", "pathParam", "queryParam", "cookie" -> Optional.empty();
                  case "queryParams" -> List.of();
                  case "cookies" -> java.util.Map.of();
                  case "body" -> "";
                  case "inputStream" -> java.io.InputStream.nullInputStream();
                  default -> null;
                });
  }
}
