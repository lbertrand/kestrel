package io.kestrel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import io.kestrel.TestKestrelFakes.FakeRequest;
import io.kestrel.concurrency.TaskScope;
import io.kestrel.exception.MediaMappingException;
import io.kestrel.exception.PayloadTooLargeException;
import io.kestrel.http.CacheControl;
import io.kestrel.http.CapturingResponse;
import io.kestrel.http.CompressionFilter;
import io.kestrel.http.ConditionalGetFilter;
import io.kestrel.http.Etag;
import io.kestrel.http.HttpHeaderNames;
import io.kestrel.http.MultipartForm;
import io.kestrel.http.SseEmitter;
import io.kestrel.http.SseEvent;
import io.kestrel.media.MediaWriter;
import io.kestrel.routing.RouterTree;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class CoreHttpAndRuntimeEdgeCasesTest {

  @Test
  void responseSupportsMultiValueHeadersCaseInsensitiveChecksAndStatusBounds() {
    Response<String> res =
        Response.ok("ok")
            .addHeader("Set-Cookie", "a=1")
            .addHeader("set-cookie", "b=2")
            .header("X-Custom", "first")
            .header("x-custom", "second");

    assertThat(res.hasHeader("SET-COOKIE")).isTrue();
    assertThat(res.allHeaders().get("Set-Cookie")).containsExactly("a=1", "b=2");
    assertThat(res.headers().get("x-custom")).isEqualTo("second");
    assertThatThrownBy(() -> Response.status(99)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Response.status(600)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @SuppressWarnings("unchecked")
  void problemDetailDeepCopiesExtensionsAndMapsServerWriteTo500() {
    List<String> nested = new ArrayList<>(List.of("v1"));
    Map<String, Object> ext = new LinkedHashMap<>();
    ext.put("nested", nested);
    ProblemDetail pd = new ProblemDetail("about:blank", "Title", 400, "detail", null, ext);
    nested.add("mutated");
    assertThat((List<String>) pd.extensions().get("nested")).containsExactly("v1");

    CapturingResponse res = CapturingResponse.buffering();
    ProblemDetailMapper mapper = ProblemDetailMapper.defaults();
    assertThat(
            mapper.handle(
                MediaMappingException.serverWrite("io fail", new IOException("broken pipe")),
                null,
                res))
        .isTrue();
    assertThat(res.statusCode()).isEqualTo(500);

    byte[] oversized = new byte[1_048_577];
    assertThatThrownBy(() -> ProblemDetail.codec().read(new ByteArrayInputStream(oversized)))
        .isInstanceOf(PayloadTooLargeException.class);
  }

  @Test
  void traceContextRejectsUnsafeTraceIds() {
    assertThat(TraceContext.fromTraceId("bad\r\ninjection")).isEmpty();
    assertThat(TraceContext.fromTraceId("bad space")).isEmpty();
    assertThat(TraceContext.fromTraceId("a".repeat(65))).isEmpty();

    TraceContext custom = TraceContext.fromTraceId("req-123_abc.1").orElseThrow();
    assertThat(custom.toTraceparent()).matches("00-[0-9a-f]{32}-[0-9a-f]{16}-01");
  }

  @Test
  void capturingResponseSpillsToPassThroughAndFiltersHandleEdgeCases() {
    CapturingResponse delegate = CapturingResponse.buffering();
    CapturingResponse wrapping = CapturingResponse.wrapping(delegate, 8);
    wrapping.header("X-Test", "1");
    wrapping.send("0123456789");
    assertThat(wrapping.isPassThrough()).isTrue();
    assertThat(new String(delegate.capturedBody(), StandardCharsets.UTF_8)).isEqualTo("0123456789");

    // CompressionFilter preserves Vary: Origin, skips 206, rejects negative q
    CompressionFilter compression = CompressionFilter.builder().minResponseBytes(10).build();
    CapturingResponse target206 = CapturingResponse.buffering();
    compression.filter(
        new FakeRequest()
            .method("GET")
            .path("/range")
            .header("Accept-Encoding", "gzip;q=-1, deflate;q=1.0"),
        target206,
        new FilterChain() {
          @Override
          public void next() {}

          @Override
          public void next(KestrelRequest r, KestrelResponse nextRes) {
            nextRes.status(206);
            nextRes.header(HttpHeaderNames.CONTENT_TYPE, MimeTypes.APPLICATION_JSON);
            nextRes.send("{\"msg\":\"" + "a".repeat(64) + "\"}");
          }
        });
    assertThat(target206.firstHeader(HttpHeaderNames.CONTENT_ENCODING)).isNull();

    CapturingResponse targetVary = CapturingResponse.buffering();
    compression.filter(
        new FakeRequest().method("GET").path("/ok").header("Accept-Encoding", "gzip"),
        targetVary,
        new FilterChain() {
          @Override
          public void next() {}

          @Override
          public void next(KestrelRequest r, KestrelResponse nextRes) {
            nextRes.status(200);
            nextRes.header(HttpHeaderNames.VARY, "Origin");
            nextRes.header(HttpHeaderNames.CONTENT_TYPE, MimeTypes.APPLICATION_JSON);
            nextRes.send("{\"msg\":\"" + "a".repeat(64) + "\"}");
          }
        });
    assertThat(targetVary.firstHeader(HttpHeaderNames.VARY)).isEqualTo("Origin, Accept-Encoding");

    // Etag parses backslash-ending tags cleanly
    Etag def = Etag.strong("def");
    assertThat(def.matchesIfNoneMatch("\"abc\\\", \"def\"")).isTrue();
    assertThatThrownBy(() -> Etag.strong("bad\tval")).isInstanceOf(IllegalArgumentException.class);

    // ConditionalGetFilter strips Content-Encoding on 304
    ConditionalGetFilter condGet = ConditionalGetFilter.builder().etag(true).build();
    CapturingResponse target304 = CapturingResponse.buffering();
    condGet.filter(
        new FakeRequest().method("GET").path("/etag").header("If-None-Match", "\"v1\""),
        target304,
        new FilterChain() {
          @Override
          public void next() {}

          @Override
          public void next(KestrelRequest r, KestrelResponse nextRes) {
            nextRes.status(200);
            nextRes.header(HttpHeaderNames.ETAG, "\"v1\"");
            nextRes.header(HttpHeaderNames.CONTENT_ENCODING, "gzip");
            nextRes.send("payload");
          }
        });
    assertThat(target304.statusCode()).isEqualTo(304);
    assertThat(target304.hasHeader(HttpHeaderNames.CONTENT_ENCODING)).isFalse();
  }

  @Test
  void multipartSupportsQuotedSemicolonsAndRejectsInvalidBoundary() {
    String body =
        "--b123\r\n"
            + "Content-Disposition: form-data; name=\"file\"; filename=\"a;b.txt\"\r\n"
            + "\r\n"
            + "hello\r\n"
            + "--b123--\r\n";
    MultipartForm form =
        MultipartForm.parse(
            "multipart/form-data; boundary=\"b123\"",
            new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)),
            1024,
            5);
    assertThat(form.part("file")).isPresent();
    assertThat(form.part("file").orElseThrow().filename()).isEqualTo("a;b.txt");

    String longBoundary = "b".repeat(71);
    assertThatThrownBy(
            () ->
                MultipartForm.parse(
                    "multipart/form-data; boundary=" + longBoundary,
                    new ByteArrayInputStream(new byte[0]),
                    1024,
                    5))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void sseEmitterCloseDoesNotDeadlockBlockedWriter() throws Exception {
    CountDownLatch inWrite = new CountDownLatch(1);
    CountDownLatch streamClosed = new CountDownLatch(1);
    OutputStream blockingOut =
        new OutputStream() {
          @Override
          public void write(int b) {}

          @Override
          public void write(byte[] b, int off, int len) throws IOException {
            inWrite.countDown();
            try {
              if (!streamClosed.await(2, TimeUnit.SECONDS)) {
                throw new IOException("timed out");
              }
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
            throw new IOException("closed");
          }

          @Override
          public void close() {
            streamClosed.countDown();
          }
        };

    KestrelResponse customOutRes =
        new KestrelResponse() {
          @Override
          public KestrelResponse status(int code) {
            return this;
          }

          @Override
          public KestrelResponse header(String name, String value) {
            return this;
          }

          @Override
          public OutputStream outputStream() {
            return blockingOut;
          }

          @Override
          public void send() {}

          @Override
          public void send(String body) {}

          @Override
          public <T> void send(T body, MediaWriter<T> writer) {}
        };

    AtomicReference<SseEmitter> emitterRef = new AtomicReference<>();
    Thread writerThread =
        Thread.ofVirtual()
            .start(
                () ->
                    customOutRes.sse(
                        emitter -> {
                          emitterRef.set(emitter);
                          emitter.send(SseEvent.of("msg", "hello"));
                        }));
    assertThat(inWrite.await(2, TimeUnit.SECONDS)).isTrue();

    emitterRef.get().close();
    assertThat(streamClosed.await(2, TimeUnit.SECONDS)).isTrue();
    writerThread.join(2000);
    assertThat(writerThread.isAlive()).isFalse();
  }

  @Test
  void taskScopeMapAllAllowsNullResultsAndRouterTreeMergeHandlesParams() {
    List<String> mapped =
        TaskScope.mapAll(List.of("a", "b"), 2, item -> "a".equals(item) ? "A" : null);
    assertThat(mapped).containsExactly("A", null);

    RouterTree parent = new RouterTree();
    RouterTree child = new RouterTree();
    child.addRoute(HttpMethod.GET, "/users", (RequestHandler) (req, res) -> res.ok("dynamic"));
    parent.merge("/orgs/{orgId}", child);
    parent.addRoute(
        HttpMethod.GET, "/orgs/admin/users", (RequestHandler) (req, res) -> res.ok("static"));

    List<Router.Route> ordered = parent.getOrderedRoutes();
    assertThat(ordered)
        .extracting(Router.Route::path)
        .containsExactly("/orgs/admin/users", "/orgs/{orgId}/users");
  }

  @Test
  void capturingResponseProblemResetsBufferAndContentTypeAndFlushesSpillover() throws Exception {
    CapturingResponse cap = CapturingResponse.buffering(32);
    cap.status(200);
    cap.header(HttpHeaderNames.CONTENT_TYPE, MimeTypes.TEXT_PLAIN);
    cap.header(HttpHeaderNames.CONTENT_ENCODING, "gzip");
    cap.send("partial-body-bytes");
    cap.problem(ProblemDetail.of(413, "Payload Too Large", "limit"));

    assertThat(cap.statusCode()).isEqualTo(413);
    assertThat(cap.headers(HttpHeaderNames.CONTENT_TYPE))
        .containsExactly("application/problem+json");
    assertThat(cap.hasHeader(HttpHeaderNames.CONTENT_ENCODING)).isFalse();
    assertThat(new String(cap.capturedBody(), StandardCharsets.UTF_8))
        .contains("\"status\":413")
        .doesNotContain("partial-body-bytes");

    AtomicBoolean delegateFlushed = new AtomicBoolean();
    CapturingResponse spillCap =
        CapturingResponse.wrapping(
            new KestrelResponse() {
              @Override
              public int statusCode() {
                return 200;
              }

              @Override
              public KestrelResponse status(int code) {
                return this;
              }

              @Override
              public KestrelResponse header(String name, String value) {
                return this;
              }

              @Override
              public OutputStream outputStream() {
                return new OutputStream() {
                  @Override
                  public void write(int b) {}

                  @Override
                  public void flush() {
                    delegateFlushed.set(true);
                  }
                };
              }

              @Override
              public void send() {}

              @Override
              public void send(String body) {}

              @Override
              public <T> void send(T body, io.kestrel.media.MediaWriter<T> writer) {}
            },
            4);
    try (OutputStream out = spillCap.outputStream()) {
      out.write("overflow!".getBytes(StandardCharsets.UTF_8));
      out.flush();
    }
    assertThat(spillCap.isPassThrough()).isTrue();
    assertThat(delegateFlushed.get()).isTrue();
  }

  @Test
  void conditionalGetSkipsBufferingWhenEtagDisabledAndPreservesCacheControlOnSpillover()
      throws Exception {
    ConditionalGetFilter noEtag =
        ConditionalGetFilter.builder()
            .cacheControl(CacheControl.builder().isPublic().maxAge(Duration.ofSeconds(60)).build())
            .etag(false)
            .build();
    ConditionalGetFilter smallEtag =
        ConditionalGetFilter.builder()
            .cacheControl(CacheControl.builder().isPublic().maxAge(Duration.ofSeconds(30)).build())
            .etag(true)
            .maxCaptureBytes(4)
            .build();
    AtomicBoolean wasBuffered = new AtomicBoolean();
    Kestrel app =
        Kestrel.create()
            .filter("/fast", noEtag)
            .filter("/spill", smallEtag)
            .routes(
                r -> {
                  r.get(
                      "/fast",
                      (req, res) -> {
                        wasBuffered.set(res instanceof CapturingResponse);
                        res.ok("fast-ok");
                      });
                  r.get(
                      "/spill",
                      (req, res) -> {
                        try (OutputStream out = res.outputStream()) {
                          out.write("overflow-payload".getBytes(StandardCharsets.UTF_8));
                        } catch (java.io.IOException e) {
                          throw new RuntimeException(e);
                        }
                      });
                })
            .build();
    app.start(0);
    try (HttpClient client = HttpClient.newHttpClient()) {
      var fastResp =
          client.send(
              HttpRequest.newBuilder(URI.create("http://localhost:" + app.actualPort() + "/fast"))
                  .GET()
                  .build(),
              HttpResponse.BodyHandlers.ofString());
      assertThat(fastResp.statusCode()).isEqualTo(200);
      assertThat(wasBuffered.get()).isFalse();
      assertThat(fastResp.headers().firstValue("Cache-Control")).contains("public, max-age=60");

      var spillResp =
          client.send(
              HttpRequest.newBuilder(URI.create("http://localhost:" + app.actualPort() + "/spill"))
                  .GET()
                  .build(),
              HttpResponse.BodyHandlers.ofString());
      assertThat(spillResp.statusCode()).isEqualTo(200);
      assertThat(spillResp.headers().firstValue("Cache-Control")).contains("public, max-age=30");
    } finally {
      app.stop();
    }
  }

  @Test
  void traceContextToTraceparentIsDeterministicAndValidHexForNonW3cTokens() {
    TraceContext custom = new TraceContext("custom-trace-1", "custom-span-1", null);
    String first = custom.toTraceparent();
    String second = custom.toTraceparent();
    assertThat(first).isEqualTo(second);
    assertThat(first).matches("^00-[0-9a-f]{32}-[0-9a-f]{16}-01$");
  }
}
