package io.kestrel.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import io.kestrel.FilterChain;
import io.kestrel.KestrelRequest;
import io.kestrel.KestrelResponse;
import io.kestrel.TraceContext;
import io.kestrel.exception.MediaMappingException;
import io.kestrel.media.MediaReader;
import io.kestrel.media.MediaWriter;

import org.junit.jupiter.api.Test;

class HttpCachingUnitTest {

  private static final MediaWriter<String> TEXT_WRITER =
      new MediaWriter<>() {
        @Override
        public String contentType() {
          return "text/plain";
        }

        @Override
        public void write(String value, OutputStream out) {
          try {
            out.write(value.getBytes(StandardCharsets.UTF_8));
          } catch (IOException e) {
            throw new IllegalStateException(e);
          }
        }
      };

  private static final MediaWriter<String> SSE_WRITER =
      new MediaWriter<>() {
        @Override
        public String contentType() {
          return "text/event-stream; charset=utf-8";
        }

        @Override
        public void write(String value, OutputStream out) {
          try {
            out.write(value.getBytes(StandardCharsets.UTF_8));
          } catch (IOException e) {
            throw new IllegalStateException(e);
          }
        }
      };

  @Test
  void capturingResponseWrapperCoversAllMethodsAndPassThrough() {
    StubResponse delegate = new StubResponse();
    CapturingResponseWrapper okEmpty = new CapturingResponseWrapper(delegate);
    okEmpty.ok();
    assertThat(okEmpty.statusCode()).isEqualTo(200);
    assertThat(okEmpty.capturedBody()).isEmpty();
    okEmpty.flushTo(delegate);
    assertThat(delegate.sendCalled).isTrue();

    CapturingResponseWrapper okText = new CapturingResponseWrapper(new StubResponse());
    okText.ok("hi");
    assertThat(okText.capturedHeaders()).containsEntry("Content-Type", "text/plain");
    assertThat(new String(okText.capturedBody(), StandardCharsets.UTF_8)).isEqualTo("hi");

    CapturingResponseWrapper okWriter = new CapturingResponseWrapper(new StubResponse());
    okWriter.ok("typed", TEXT_WRITER);
    assertThat(okWriter.capturedHeaders()).containsEntry("Content-Type", "text/plain");

    CapturingResponseWrapper createdLoc = new CapturingResponseWrapper(new StubResponse());
    createdLoc.created("/items/1");
    assertThat(createdLoc.statusCode()).isEqualTo(201);
    assertThat(createdLoc.capturedHeaders()).containsEntry("Location", "/items/1");

    CapturingResponseWrapper createdBody = new CapturingResponseWrapper(new StubResponse());
    createdBody.created("b", TEXT_WRITER);
    assertThat(createdBody.statusCode()).isEqualTo(201);
    assertThat(new String(createdBody.capturedBody(), StandardCharsets.UTF_8)).isEqualTo("b");

    CapturingResponseWrapper createdBodyLoc = new CapturingResponseWrapper(new StubResponse());
    createdBodyLoc.created("b", TEXT_WRITER, "/items/2");
    assertThat(createdBodyLoc.capturedHeaders()).containsEntry("Location", "/items/2");
    assertThat(new String(createdBodyLoc.capturedBody(), StandardCharsets.UTF_8)).isEqualTo("b");

    CapturingResponseWrapper noContent = new CapturingResponseWrapper(new StubResponse());
    noContent.noContent();
    assertThat(noContent.statusCode()).isEqualTo(204);

    CapturingResponseWrapper nfEmpty = new CapturingResponseWrapper(new StubResponse());
    nfEmpty.notFound();
    assertThat(nfEmpty.statusCode()).isEqualTo(404);

    CapturingResponseWrapper nfText = new CapturingResponseWrapper(new StubResponse());
    nfText.notFound("missing");
    assertThat(nfText.statusCode()).isEqualTo(404);
    assertThat(new String(nfText.capturedBody(), StandardCharsets.UTF_8)).isEqualTo("missing");

    CapturingResponseWrapper nfWriter = new CapturingResponseWrapper(new StubResponse());
    nfWriter.notFound("missing", TEXT_WRITER);
    assertThat(nfWriter.statusCode()).isEqualTo(404);
    assertThat(new String(nfWriter.capturedBody(), StandardCharsets.UTF_8)).isEqualTo("missing");

    CapturingResponseWrapper brText = new CapturingResponseWrapper(new StubResponse());
    brText.badRequest("bad");
    assertThat(brText.statusCode()).isEqualTo(400);
    assertThat(new String(brText.capturedBody(), StandardCharsets.UTF_8)).isEqualTo("bad");

    CapturingResponseWrapper brWriter = new CapturingResponseWrapper(new StubResponse());
    brWriter.badRequest("bad", TEXT_WRITER);
    assertThat(brWriter.statusCode()).isEqualTo(400);
    assertThat(new String(brWriter.capturedBody(), StandardCharsets.UTF_8)).isEqualTo("bad");

    brWriter.header("Content-Length", "3");
    brWriter.removeHeader("content-length");
    assertThat(brWriter.hasHeader("Content-Length")).isFalse();

    StubResponse failing = new StubResponse();
    failing.failOnOutputStream = true;
    assertThatThrownBy(() -> brWriter.flushTo(failing)).isInstanceOf(MediaMappingException.class);

    // SSE passThrough
    StubResponse sseDelegate = new StubResponse();
    CapturingResponseWrapper sseWrapper = new CapturingResponseWrapper(sseDelegate);
    sseWrapper.status(200);
    sseWrapper.send("data: 1\n\n", SSE_WRITER);
    assertThat(sseWrapper.isPassThrough()).isTrue();
    assertThat(sseWrapper.statusCode()).isEqualTo(200);
    sseWrapper.status(200);
    sseWrapper.header("X-Extra", "1");
    sseWrapper.send("more");
    sseWrapper.send();
    sseWrapper.send("typed", TEXT_WRITER);
    assertThat(sseDelegate.headers).containsEntry("X-Extra", "1");
    assertThat(sseDelegate.sendCalled).isTrue();
    assertThat(new String(sseDelegate.written.toByteArray(), StandardCharsets.UTF_8))
        .contains("data: 1")
        .contains("more")
        .contains("typed");
  }

  @Test
  void compressionFilterCoversBoundariesVaryAndScope() {
    // Exact minResponseBytes boundary (equal -> compressed; minus 1 -> uncompressed)
    CompressionFilter exactFilter =
        CompressionFilter.builder()
            .minResponseBytes(10)
            .gzipEnabled(true)
            .deflateEnabled(false)
            .build();
    StubRequest req = new StubRequest("GET", "/docs");
    req.headersMap.put("Accept-Encoding", List.of("gzip;q=1.0, deflate;q=1.0"));
    StubResponse resExact = new StubResponse();
    exactFilter.filter(
        req,
        resExact,
        chainWith(
            (r, w) -> {
              w.header("Vary", "Origin");
              w.header("Content-Length", "10");
              w.ok("0123456789");
            }));
    assertThat(resExact.headers).containsEntry("Content-Encoding", "gzip");
    assertThat(resExact.headers).containsEntry("Vary", "Origin, Accept-Encoding");
    assertThat(resExact.headers).doesNotContainKey("Content-Length");

    // No Content-Type -> not compressed; Content-Type with charset -> compressed
    StubResponse resNoCt = new StubResponse();
    exactFilter.filter(
        req,
        resNoCt,
        chainWith(
            (r, w) -> {
              try {
                w.outputStream().write("0123456789".getBytes(StandardCharsets.UTF_8));
              } catch (IOException e) {
                throw new IllegalStateException(e);
              }
            }));
    assertThat(resNoCt.headers).doesNotContainKey("Content-Encoding");

    StubResponse resCtCharset = new StubResponse();
    exactFilter.filter(
        req,
        resCtCharset,
        chainWith(
            (r, w) -> {
              w.header("Content-Type", "text/plain; charset=utf-8");
              w.ok("0123456789");
            }));
    assertThat(resCtCharset.headers).containsEntry("Content-Encoding", "gzip");

    // Route-scoped CompressionFilter
    CompressionFilter routeFilter =
        CompressionFilter.builder().forRoute("GET", "/r/{id}").minResponseBytes(0).build();
    StubResponse routeHit = new StubResponse();
    StubRequest routeReq = new StubRequest("GET", "/r/1");
    routeReq.headersMap.put("Accept-Encoding", List.of("gzip"));
    routeFilter.filter(routeReq, routeHit, chainWith((r, w) -> w.ok("hi")));
    assertThat(routeHit.headers).containsEntry("Content-Encoding", "gzip");

    AtomicBoolean routeMiss = new AtomicBoolean(false);
    routeFilter.filter(
        new StubRequest("POST", "/r/1"),
        new StubResponse(),
        new FilterChain() {
          @Override
          public void next() {
            routeMiss.set(true);
          }

          @Override
          public void next(KestrelRequest request, KestrelResponse response) {}
        });
    assertThat(routeMiss.get()).isTrue();

    StubResponse resBelow = new StubResponse();
    exactFilter.filter(req, resBelow, chainWith((r, w) -> w.ok("012345678")));
    assertThat(resBelow.headers).doesNotContainKey("Content-Encoding");

    // Existing Vary: Accept-Encoding is not duplicated; invalid q=abc -> 0.0 -> uncompressed
    StubRequest badQReq = new StubRequest("GET", "/docs");
    badQReq.headersMap.put("Accept-Encoding", List.of("gzip;q=abc"));
    StubResponse resBadQ = new StubResponse();
    exactFilter.filter(
        badQReq,
        resBadQ,
        chainWith(
            (r, w) -> {
              w.header("Vary", "Accept-Encoding");
              w.ok("0123456789");
            }));
    assertThat(resBadQ.headers).doesNotContainKey("Content-Encoding");
    assertThat(resBadQ.headers).containsEntry("Vary", "Accept-Encoding");

    // Prefix & route non-matching passes through
    CompressionFilter prefixFilter = CompressionFilter.builder().forPathPrefix("/api").build();
    AtomicBoolean passed = new AtomicBoolean(false);
    prefixFilter.filter(
        new StubRequest("GET", "/other"),
        new StubResponse(),
        new FilterChain() {
          @Override
          public void next() {
            passed.set(true);
          }

          @Override
          public void next(KestrelRequest request, KestrelResponse response) {}
        });
    assertThat(passed.get()).isTrue();

    // 304 skipped
    StubResponse res304 = new StubResponse();
    exactFilter.filter(
        req, res304, chainWith((r, w) -> w.notModified(Etag.strong("v1"), CacheControl.noCache())));
    assertThat(res304.statusCode()).isEqualTo(304);
    assertThat(res304.headers).doesNotContainKey("Content-Encoding");
  }

  @Test
  void conditionalGetFilterCoversHeadPrefixAndCustomHeaders() {
    ConditionalGetFilter filter =
        ConditionalGetFilter.builder()
            .forPathPrefix("/api")
            .cacheControl(CacheControl.publicMaxAge(Duration.ofSeconds(60)))
            .etag(true)
            .build();

    StubRequest headReq = new StubRequest("HEAD", "/api/items");
    StubResponse headRes = new StubResponse();
    filter.filter(headReq, headRes, chainWith((r, w) -> w.ok("payload")));
    assertThat(headRes.statusCode()).isEqualTo(200);
    String etag = headRes.headers.get("ETag");
    assertThat(etag).isNotNull();

    // HEAD with matching If-None-Match -> 304
    headReq.headersMap.put("If-None-Match", List.of(etag));
    StubResponse head304 = new StubResponse();
    filter.filter(headReq, head304, chainWith((r, w) -> w.ok("payload")));
    assertThat(head304.statusCode()).isEqualTo(304);
    assertThat(head304.written.toByteArray()).isEmpty();

    // Out-of-scope path passes through
    AtomicBoolean passed = new AtomicBoolean(false);
    filter.filter(
        new StubRequest("GET", "/health"),
        new StubResponse(),
        new FilterChain() {
          @Override
          public void next() {
            passed.set(true);
          }

          @Override
          public void next(KestrelRequest request, KestrelResponse response) {}
        });
    assertThat(passed.get()).isTrue();

    // Handler already set ETag & Cache-Control -> preserved
    StubRequest customReq = new StubRequest("GET", "/api/custom");
    StubResponse customRes = new StubResponse();
    filter.filter(
        customReq,
        customRes,
        chainWith(
            (r, w) -> {
              w.etag(Etag.strong("custom"));
              w.cacheControl(CacheControl.noStore());
              w.ok("body");
            }));
    assertThat(customRes.headers).containsEntry("ETag", "\"custom\"");
    assertThat(customRes.headers).containsEntry("Cache-Control", "no-store");
  }

  @Test
  void conditionalGetHonorsHandlerEtagAndOmitsCacheControlOnErrors() {
    ConditionalGetFilter filter =
        ConditionalGetFilter.builder()
            .forPathPrefix("/api")
            .cacheControl(CacheControl.publicMaxAge(Duration.ofMinutes(1)))
            .etag(true)
            .build();

    StubRequest ifNoneMatchReq = new StubRequest("GET", "/api/custom");
    ifNoneMatchReq.headersMap.put("If-None-Match", List.of("\"custom-v1\""));
    StubResponse notModifiedRes = new StubResponse();
    filter.filter(
        ifNoneMatchReq,
        notModifiedRes,
        chainWith(
            (r, w) -> {
              w.etag(Etag.strong("custom-v1"));
              w.ok("body");
            }));
    assertThat(notModifiedRes.statusCode).isEqualTo(304);
    assertThat(notModifiedRes.written.toByteArray()).isEmpty();

    StubRequest notFoundReq = new StubRequest("GET", "/api/missing");
    StubResponse notFoundRes = new StubResponse();
    filter.filter(notFoundReq, notFoundRes, chainWith((r, w) -> w.notFound("missing")));
    assertThat(notFoundRes.statusCode).isEqualTo(404);
    assertThat(notFoundRes.headers).doesNotContainKey("Cache-Control");
    assertThat(notFoundRes.headers).doesNotContainKey("ETag");

    List<String> flushedCookies = new java.util.ArrayList<>();
    StubResponse multiHeaderTarget =
        new StubResponse() {
          @Override
          public KestrelResponse header(String name, String value) {
            if ("Set-Cookie".equalsIgnoreCase(name)) {
              flushedCookies.add(value);
            }
            return super.header(name, value);
          }
        };
    CapturingResponseWrapper wrapper = new CapturingResponseWrapper(multiHeaderTarget);
    wrapper.header("Set-Cookie", "a=1");
    wrapper.header("Set-Cookie", "b=2");
    wrapper.ok("ok");
    wrapper.flushTo(multiHeaderTarget);
    assertThat(flushedCookies).containsExactly("a=1", "b=2");
  }

  private interface RouteHandler {
    void handle(KestrelRequest req, KestrelResponse res);
  }

  private static FilterChain chainWith(RouteHandler handler) {
    return new FilterChain() {
      @Override
      public void next() {}

      @Override
      public void next(KestrelRequest request, KestrelResponse response) {
        handler.handle(request, response);
      }
    };
  }

  private static final class StubRequest implements KestrelRequest {
    private final String method;
    private final String path;
    final Map<String, List<String>> headersMap = new LinkedHashMap<>();

    StubRequest(String method, String path) {
      this.method = method;
      this.path = path;
    }

    @Override
    public Optional<String> pathParam(String name) {
      return Optional.empty();
    }

    @Override
    public <T> Optional<T> pathParam(String name, Class<T> type) {
      return Optional.empty();
    }

    @Override
    public Optional<String> queryParam(String name) {
      return Optional.empty();
    }

    @Override
    public <T> Optional<T> queryParam(String name, Class<T> type) {
      return Optional.empty();
    }

    @Override
    public List<String> queryParams(String name) {
      return List.of();
    }

    @Override
    public InputStream inputStream() {
      return new ByteArrayInputStream(new byte[0]);
    }

    @Override
    public <T> T body(MediaReader<T> reader) {
      return reader.read(inputStream());
    }

    @Override
    public String body() {
      return "";
    }

    @Override
    public Optional<String> header(String name) {
      List<String> list = headers(name);
      return list.isEmpty() ? Optional.empty() : Optional.of(list.getFirst());
    }

    @Override
    public <T> Optional<T> header(String name, Class<T> type) {
      return Optional.empty();
    }

    @Override
    public List<String> headers(String name) {
      return headersMap.getOrDefault(name, List.of());
    }

    @Override
    public Map<String, List<String>> headers() {
      return headersMap;
    }

    @Override
    public Optional<String> cookie(String name) {
      return Optional.empty();
    }

    @Override
    public <T> Optional<T> cookie(String name, Class<T> type) {
      return Optional.empty();
    }

    @Override
    public Map<String, List<String>> cookies() {
      return Map.of();
    }

    @Override
    public String method() {
      return method;
    }

    @Override
    public String path() {
      return path;
    }

    @Override
    public String uri() {
      return "http://localhost" + path;
    }

    @Override
    public Optional<String> remoteAddress() {
      return Optional.empty();
    }

    @Override
    public String traceId() {
      return "trace";
    }

    @Override
    public Optional<TraceContext> traceContext() {
      return Optional.empty();
    }
  }

  private static class StubResponse implements KestrelResponse {
    private int statusCode = 200;
    final Map<String, String> headers = new LinkedHashMap<>();
    final ByteArrayOutputStream written = new ByteArrayOutputStream();
    boolean sendCalled;
    boolean failOnOutputStream;

    @Override
    public int statusCode() {
      return statusCode;
    }

    @Override
    public KestrelResponse status(int code) {
      this.statusCode = code;
      return this;
    }

    @Override
    public KestrelResponse header(String name, String value) {
      headers.put(name, value);
      return this;
    }

    @Override
    public OutputStream outputStream() {
      if (failOnOutputStream) {
        return new OutputStream() {
          @Override
          public void write(int b) throws IOException {
            throw new IOException("fail");
          }

          @Override
          public void write(byte[] b, int off, int len) throws IOException {
            throw new IOException("fail");
          }
        };
      }
      return written;
    }

    @Override
    public void send() {
      sendCalled = true;
    }

    @Override
    public void send(String body) {
      written.writeBytes(body.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public <T> void send(T body, MediaWriter<T> writer) {
      writer.write(body, written);
    }

    @Override
    public void ok() {
      status(200);
      send();
    }

    @Override
    public void ok(String body) {
      status(200);
      send(body);
    }

    @Override
    public <T> void ok(T body, MediaWriter<T> writer) {
      status(200);
      send(body, writer);
    }

    @Override
    public void created(String location) {
      status(201);
      send();
    }

    @Override
    public <T> void created(T body, MediaWriter<T> writer) {
      status(201);
      send(body, writer);
    }

    @Override
    public <T> void created(T body, MediaWriter<T> writer, String location) {
      status(201);
      send(body, writer);
    }

    @Override
    public void noContent() {
      status(204);
      send();
    }

    @Override
    public void notFound() {
      status(404);
      send();
    }

    @Override
    public void notFound(String body) {
      status(404);
      send(body);
    }

    @Override
    public <T> void notFound(T body, MediaWriter<T> writer) {
      status(404);
      send(body, writer);
    }

    @Override
    public void badRequest(String body) {
      status(400);
      send(body);
    }

    @Override
    public <T> void badRequest(T body, MediaWriter<T> writer) {
      status(400);
      send(body, writer);
    }
  }
}
