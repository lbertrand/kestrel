package io.kestrel.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import io.kestrel.FilterChain;
import io.kestrel.KestrelRequest;
import io.kestrel.KestrelResponse;
import io.kestrel.MimeTypes;
import io.kestrel.ProblemDetail;
import io.kestrel.TraceContext;
import io.kestrel.exception.PayloadTooLargeException;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class CapturingResponseAndTraceMutationTest {

  @Test
  void boundedOutputStreamSpillsFlushesClosesAndDelegatesPassThroughProblem() throws Exception {
    CapturingResponse delegate = CapturingResponse.buffering(64);
    CapturingResponse wrapped = CapturingResponse.wrapping(delegate, 4);
    try (OutputStream out = wrapped.outputStream()) {
      out.write('a');
      out.write('b');
      // Exceeding 4 bytes spills pre-buffered "ab" + "cde" to delegate
      out.write("cde".getBytes(StandardCharsets.UTF_8));
      out.write('f');
      out.flush();
    }
    assertThat(wrapped.isPassThrough()).isTrue();
    assertThat(wrapped.capturedBodyLength()).isZero();
    assertThat(new String(delegate.capturedBody(), StandardCharsets.UTF_8)).isEqualTo("abcdef");

    wrapped.problem(ProblemDetail.of(400, "Bad", "details"));
    assertThat(delegate.statusCode()).isEqualTo(400);

    CapturingResponse unbacked = CapturingResponse.buffering(2);
    try (OutputStream out = unbacked.outputStream()) {
      out.write('a');
      out.write('b');
      assertThatThrownBy(() -> out.write('c')).isInstanceOf(PayloadTooLargeException.class);
    }
  }

  @Test
  void conditionalGetFilterHandlesNoOpScopeStatusesAndHeaderStrippingOn304() {
    ConditionalGetFilter noop = ConditionalGetFilter.builder().etag(false).build();
    AtomicInteger nextCalls = new AtomicInteger();
    noop.filter(
        req("GET", "/a", Map.of()), CapturingResponse.buffering(), nextCalls::incrementAndGet);
    assertThat(nextCalls.get()).isEqualTo(1);

    ConditionalGetFilter scoped =
        ConditionalGetFilter.builder()
            .forRoute("GET", "/items")
            .cacheControl(CacheControl.builder().maxAge(Duration.ofSeconds(60)).build())
            .build();
    CapturingResponse postRes = CapturingResponse.buffering();
    scoped.filter(req("POST", "/items", Map.of()), postRes, chain(r -> r.status(200).send("ok")));
    assertThat(postRes.capturedHeaders()).doesNotContainKey(HttpHeaderNames.CACHE_CONTROL);

    CapturingResponse mismatch = CapturingResponse.buffering();
    scoped.filter(req("GET", "/other", Map.of()), mismatch, chain(r -> r.status(200).send("ok")));
    assertThat(mismatch.capturedHeaders()).doesNotContainKey(HttpHeaderNames.CACHE_CONTROL);

    CapturingResponse res299 = CapturingResponse.buffering();
    scoped.filter(req("GET", "/items", Map.of()), res299, chain(r -> r.status(299).send("ok")));
    assertThat(res299.capturedHeaders()).containsKey(HttpHeaderNames.CACHE_CONTROL);

    CapturingResponse res300 = CapturingResponse.buffering();
    scoped.filter(req("GET", "/items", Map.of()), res300, chain(r -> r.status(300).send("redir")));
    assertThat(res300.capturedHeaders()).doesNotContainKey(HttpHeaderNames.CACHE_CONTROL);

    // 304 strips Content-Type, Content-Length, Content-Encoding
    Etag etag = Etag.fromBytes("ok".getBytes(StandardCharsets.UTF_8));
    CapturingResponse res304 = CapturingResponse.buffering();
    scoped.filter(
        req("GET", "/items", Map.of("If-None-Match", etag.value())),
        res304,
        chain(
            r -> {
              r.header(HttpHeaderNames.CONTENT_LENGTH, "2");
              r.header(HttpHeaderNames.CONTENT_ENCODING, "gzip");
              r.status(200).send("ok");
            }));
    assertThat(res304.statusCode()).isEqualTo(304);
    assertThat(res304.capturedHeaders())
        .doesNotContainKeys(
            HttpHeaderNames.CONTENT_TYPE,
            HttpHeaderNames.CONTENT_LENGTH,
            HttpHeaderNames.CONTENT_ENCODING);
  }

  @Test
  void traceContextTokenBoundariesAndWrapDelegation() {
    String max64 = "aAzZ09._-" + "x".repeat(55);
    assertThat(max64).hasSize(64);
    assertThat(new TraceContext(max64, "s1", null).traceId()).isEqualTo(max64);
    assertThatThrownBy(() -> new TraceContext(max64 + "x", "s1", null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new TraceContext("bad/token", "s1", null))
        .isInstanceOf(IllegalArgumentException.class);

    assertThat(TraceContext.fromTraceparent("00-" + "0".repeat(32) + "-" + "1".repeat(16) + "-01"))
        .isEmpty();
    assertThat(TraceContext.fromTraceparent("00-" + "a".repeat(32) + "-" + "b".repeat(16) + "-01"))
        .isPresent();

    CapturingResponse delegate = CapturingResponse.buffering();
    CapturingResponse wrapped =
        CapturingResponse.wrapping(delegate, (name, val) -> MimeTypes.TEXT_PLAIN.equals(val), 10);
    wrapped.header(HttpHeaderNames.CONTENT_TYPE, MimeTypes.TEXT_PLAIN);
    wrapped.send("hello");
    assertThat(wrapped.isPassThrough()).isTrue();
    assertThat(new String(delegate.capturedBody(), StandardCharsets.UTF_8)).isEqualTo("hello");
    wrapped.status(201);
    assertThat(wrapped.statusCode()).isEqualTo(201);
    assertThat(delegate.statusCode()).isEqualTo(201);
    wrapped.send(" world");
    assertThat(new String(delegate.capturedBody(), StandardCharsets.UTF_8))
        .isEqualTo("hello world");

    io.kestrel.media.MediaWriter<String> writer =
        new io.kestrel.media.MediaWriter<>() {
          @Override
          public String contentType() {
            return MimeTypes.TEXT_PLAIN;
          }

          @Override
          public void write(String value, java.io.OutputStream out) {
            try {
              out.write(value.getBytes(StandardCharsets.UTF_8));
            } catch (java.io.IOException e) {
              throw new java.io.UncheckedIOException(e);
            }
          }
        };
    wrapped.send("!", writer);
    assertThat(new String(delegate.capturedBody(), StandardCharsets.UTF_8))
        .isEqualTo("hello world!");

    String traceparent =
        TraceContext.fromHeaders(
                name -> "X-Trace-Id".equalsIgnoreCase(name) ? "my-non-hex-id" : null)
            .toTraceparent();
    assertThat(traceparent).matches("00-[0-9a-f]{32}-[0-9a-f]{16}-01");
  }

  @Test
  void minimalJsonParserAndRoutePathMatcherCoverExactBoundaries() {
    assertThat(io.kestrel.media.MinimalJsonParser.parseObject("{}")).isEmpty();
    assertThat(io.kestrel.media.MinimalJsonParser.parse(" { \"a\" : [ ] } "))
        .isEqualTo(Map.of("a", List.of()));
    String depth32 = "[".repeat(32) + "1" + "]".repeat(32);
    String depth33 = "[".repeat(33) + "1" + "]".repeat(33);
    assertThat(io.kestrel.media.MinimalJsonParser.parse(depth32)).isNotNull();
    assertThatThrownBy(() -> io.kestrel.media.MinimalJsonParser.parse(depth33))
        .isInstanceOf(IllegalArgumentException.class);

    assertThat(RoutePathMatcher.normalizePrefix("a/", "p")).isEqualTo("/a");
    assertThat(RoutePathMatcher.matchesPrefix("/", "/anything")).isTrue();
    assertThat(RoutePathMatcher.matchesPrefix("a", "/a")).isFalse();
    assertThat(RoutePathMatcher.matchesPrefix("/*", "/x")).isTrue();
    assertThat(RoutePathMatcher.matchesSegments(List.of(), "/")).isTrue();
    assertThat(RoutePathMatcher.matchesSegments(List.of("a"), "a/b")).isFalse();
    assertThat(RoutePathMatcher.matchesSegments(List.of("a"), "/a/")).isTrue();

    assertThatThrownBy(() -> CapturingResponse.buffering(0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> CapturingResponse.wrapping(CapturingResponse.buffering(), 0))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void capturingResponseSendByteArrayAndPassThroughWriterBranches() {
    CapturingResponse buffered = CapturingResponse.buffering(8);
    buffered.send(new byte[0]);
    assertThat(buffered.capturedBodyLength()).isZero();
    buffered.send("xxhelloxx".getBytes(StandardCharsets.UTF_8), 2, 5);
    assertThat(new String(buffered.capturedBody(), StandardCharsets.UTF_8)).isEqualTo("hello");

    assertThatThrownBy(() -> buffered.send("12345".getBytes(StandardCharsets.UTF_8)))
        .isInstanceOf(PayloadTooLargeException.class);
    assertThatThrownBy(() -> buffered.send((byte[]) null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> buffered.send(new byte[2], 1, 2))
        .isInstanceOf(IndexOutOfBoundsException.class);

    // Spill to delegate via send(byte[], off, len) and forward when already passThrough
    CapturingResponse delegate = CapturingResponse.buffering(64);
    CapturingResponse wrapped = CapturingResponse.wrapping(delegate, 4);
    wrapped.send("abcdef".getBytes(StandardCharsets.UTF_8), 1, 5);
    assertThat(wrapped.isPassThrough()).isTrue();
    wrapped.send("gh".getBytes(StandardCharsets.UTF_8));
    assertThat(new String(delegate.capturedBody(), StandardCharsets.UTF_8)).isEqualTo("bcdefgh");

    // Pass-through triggered by MediaWriter contentType (SSE)
    CapturingResponse sseDelegate = CapturingResponse.buffering(64);
    CapturingResponse sseWrapped = CapturingResponse.wrapping(sseDelegate, 32);
    sseWrapped.send(
        "data: 1\n\n",
        new io.kestrel.media.MediaWriter<>() {
          @Override
          public String contentType() {
            return MimeTypes.TEXT_EVENT_STREAM;
          }

          @Override
          public void write(String value, OutputStream out) {
            try {
              out.write(value.getBytes(StandardCharsets.UTF_8));
            } catch (java.io.IOException e) {
              throw new IllegalStateException(e);
            }
          }
        });
    assertThat(sseWrapped.isPassThrough()).isTrue();
    assertThat(new String(sseDelegate.capturedBody(), StandardCharsets.UTF_8))
        .isEqualTo("data: 1\n\n");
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

  private static KestrelRequest req(String method, String path, Map<String, String> headers) {
    return (KestrelRequest)
        java.lang.reflect.Proxy.newProxyInstance(
            KestrelRequest.class.getClassLoader(),
            new Class<?>[] {KestrelRequest.class},
            (p, m, a) ->
                switch (m.getName()) {
                  case "method" -> method;
                  case "path", "uri" -> path;
                  case "header" ->
                      a != null && a.length == 1
                          ? Optional.ofNullable(headers.get(a[0]))
                          : Optional.empty();
                  case "headers" ->
                      a != null && a.length == 1 && headers.containsKey(a[0])
                          ? List.of(headers.get(a[0]))
                          : List.of();
                  case "pathParam", "queryParam", "cookie" -> Optional.empty();
                  case "queryParams" -> List.of();
                  case "cookies" -> Map.of();
                  case "body" -> "";
                  case "inputStream" -> java.io.InputStream.nullInputStream();
                  default -> null;
                });
  }
}
