package io.kestrel.idempotency;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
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
import io.kestrel.exception.PayloadTooLargeException;
import io.kestrel.media.MediaReader;
import io.kestrel.media.MediaWriter;

import org.junit.jupiter.api.Test;

class IdempotencyWrappersTest {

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

  private static final MediaWriter<String> BLANK_CT_WRITER =
      new MediaWriter<>() {
        @Override
        public String contentType() {
          return " ";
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
  void bufferedRequestDelegatesAllMetadataAndReplaysBody() {
    byte[] bodyBytes = "{\"x\":1}".getBytes(StandardCharsets.UTF_8);
    StubRequest delegate = new StubRequest("POST", "/orders/42", bodyBytes);
    BufferedKestrelRequest buffered = new BufferedKestrelRequest(delegate, bodyBytes);

    assertEquals(Optional.of("42"), buffered.pathParam("id"));
    assertEquals(Optional.of(42), buffered.pathParam("id", Integer.class));
    assertEquals(Optional.of("true"), buffered.queryParam("verbose"));
    assertEquals(Optional.of(Boolean.TRUE), buffered.queryParam("verbose", Boolean.class));
    assertEquals(List.of("a", "b"), buffered.queryParams("tag"));
    assertEquals("{\"x\":1}", buffered.body());
    MediaReader<String> reader =
        in -> {
          try {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
          } catch (IOException e) {
            throw new IllegalStateException(e);
          }
        };
    assertEquals("{\"x\":1}", buffered.body(reader));
    assertEquals(Optional.of("k1"), buffered.header("Idempotency-Key"));
    assertEquals(Optional.of(1), buffered.header("X-Count", Integer.class));
    assertEquals(List.of("v1"), buffered.headers("X-Multi"));
    assertEquals(Map.of("Idempotency-Key", List.of("k1")), buffered.headers());
    assertEquals(Optional.of("c1"), buffered.cookie("session"));
    assertEquals(Optional.of(9), buffered.cookie("num", Integer.class));
    assertEquals(Map.of("session", List.of("c1")), buffered.cookies());
    assertEquals("POST", buffered.method());
    assertEquals("/orders/42", buffered.path());
    assertEquals("http://localhost/orders/42?verbose=true", buffered.uri());
    assertEquals(Optional.of("127.0.0.1"), buffered.remoteAddress());
    assertEquals("trace-123", buffered.traceId());
    assertTrue(buffered.traceContext().isPresent());
  }

  @Test
  void capturingResponseCoversAllConvenienceMethodsAndFlush() {
    CapturingKestrelResponse okEmpty = new CapturingKestrelResponse();
    okEmpty.ok();
    assertEquals(200, okEmpty.statusCode());
    assertEquals(0, okEmpty.capturedBody().length);

    StubResponse targetEmpty = new StubResponse();
    okEmpty.flushTo(targetEmpty);
    assertEquals(200, targetEmpty.statusCode());
    assertTrue(targetEmpty.sendCalled);

    CapturingKestrelResponse okText = new CapturingKestrelResponse();
    okText.ok("hello");
    assertEquals(200, okText.statusCode());
    assertEquals("hello", new String(okText.capturedBody(), StandardCharsets.UTF_8));

    CapturingKestrelResponse okWriter = new CapturingKestrelResponse();
    okWriter.ok("typed", TEXT_WRITER);
    assertEquals("text/plain", okWriter.capturedHeaders().get("Content-Type"));

    CapturingKestrelResponse createdLoc = new CapturingKestrelResponse();
    createdLoc.created("/items/1");
    assertEquals(201, createdLoc.statusCode());
    assertEquals("/items/1", createdLoc.capturedHeaders().get("Location"));

    CapturingKestrelResponse createdBody = new CapturingKestrelResponse();
    createdBody.created("item", TEXT_WRITER);
    assertEquals(201, createdBody.statusCode());

    CapturingKestrelResponse createdBodyLoc = new CapturingKestrelResponse();
    createdBodyLoc.created("item", BLANK_CT_WRITER, "/items/2");
    assertEquals(201, createdBodyLoc.statusCode());
    assertEquals("/items/2", createdBodyLoc.capturedHeaders().get("Location"));

    CapturingKestrelResponse noContent = new CapturingKestrelResponse();
    noContent.noContent();
    assertEquals(204, noContent.statusCode());

    CapturingKestrelResponse notFoundEmpty = new CapturingKestrelResponse();
    notFoundEmpty.notFound();
    assertEquals(404, notFoundEmpty.statusCode());

    CapturingKestrelResponse notFoundText = new CapturingKestrelResponse();
    notFoundText.notFound("missing");
    assertEquals(404, notFoundText.statusCode());

    CapturingKestrelResponse notFoundWriter = new CapturingKestrelResponse();
    notFoundWriter.notFound("missing", TEXT_WRITER);
    assertEquals(404, notFoundWriter.statusCode());

    CapturingKestrelResponse badReqText = new CapturingKestrelResponse();
    badReqText.badRequest("bad");
    assertEquals(400, badReqText.statusCode());

    CapturingKestrelResponse badReqWriter = new CapturingKestrelResponse();
    badReqWriter.badRequest("bad", TEXT_WRITER);
    assertEquals(400, badReqWriter.statusCode());

    StubResponse targetBody = new StubResponse();
    badReqWriter.flushTo(targetBody);
    assertEquals(400, targetBody.statusCode());
    assertArrayEquals("bad".getBytes(StandardCharsets.UTF_8), targetBody.written.toByteArray());

    StubResponse failingTarget = new StubResponse();
    failingTarget.failOnOutputStream = true;
    assertThrows(MediaMappingException.class, () -> badReqWriter.flushTo(failingTarget));
  }

  @Test
  void idempotencyRecordEqualsHashCodeToStringAndValidation() {
    Instant exp = Instant.now().plusSeconds(60);
    IdempotencyRecord r1 =
        new IdempotencyRecord(
            " k1 ",
            " h1 ",
            IdempotencyRecord.State.COMPLETED,
            201,
            Map.of("Content-Type", "application/json"),
            "{\"ok\":true}".getBytes(StandardCharsets.UTF_8),
            exp);
    IdempotencyRecord r2 =
        new IdempotencyRecord(
            "k1",
            "h1",
            IdempotencyRecord.State.COMPLETED,
            201,
            Map.of("Content-Type", "application/json"),
            "{\"ok\":true}".getBytes(StandardCharsets.UTF_8),
            exp);
    IdempotencyRecord emptyBody =
        new IdempotencyRecord(
            "k2", "h2", IdempotencyRecord.State.IN_PROGRESS, 0, Map.of(), new byte[0], exp);

    assertEquals(r1, r1);
    assertEquals(r1, r2);
    assertEquals(r1.hashCode(), r2.hashCode());
    assertNotEquals(r1, null);
    assertNotEquals(r1, "other");
    assertNotEquals(r1, emptyBody);
    assertTrue(r1.toString().contains("IdempotencyRecord[key=k1"));
    assertEquals(0, emptyBody.body().length);

    assertThrows(
        IllegalArgumentException.class,
        () ->
            new IdempotencyRecord(
                " ", "h", IdempotencyRecord.State.COMPLETED, 200, Map.of(), new byte[0], exp));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new IdempotencyRecord(
                "k", " ", IdempotencyRecord.State.COMPLETED, 200, Map.of(), new byte[0], exp));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new IdempotencyRecord(
                "k", "h", IdempotencyRecord.State.COMPLETED, -1, Map.of(), new byte[0], exp));
  }

  @Test
  void filterCoversRouteMatchingRequiredHeaderBodyLimitAndAbandonOnFailure() {
    InMemoryIdempotencyStore store = InMemoryIdempotencyStore.builder().build();
    IdempotencyFilter routeFilter =
        IdempotencyFilter.builder(store)
            .forRoute("POST", "/tenants/{tenantId}/orders")
            .required(true)
            .maxBodyBytes(8)
            .ttl(Duration.ofMinutes(5))
            .build();

    // Non-matching method passes through
    StubRequest getReq = new StubRequest("GET", "/tenants/t1/orders", new byte[0]);
    StubResponse getRes = new StubResponse();
    AtomicBoolean passed = new AtomicBoolean(false);
    routeFilter.filter(
        getReq,
        getRes,
        new FilterChain() {
          @Override
          public void next() {
            passed.set(true);
          }

          @Override
          public void next(KestrelRequest req, KestrelResponse res) {
            passed.set(true);
          }
        });
    assertTrue(passed.get());

    // Non-matching path length passes through
    StubRequest wrongPath = new StubRequest("POST", "/tenants/t1", new byte[0]);
    passed.set(false);
    routeFilter.filter(
        wrongPath,
        new StubResponse(),
        new FilterChain() {
          @Override
          public void next() {
            passed.set(true);
          }

          @Override
          public void next(KestrelRequest req, KestrelResponse res) {
            passed.set(true);
          }
        });
    assertTrue(passed.get());

    // Missing required header returns 400
    StubRequest missingHeader =
        new StubRequest("POST", "/tenants/t1/orders", "{\"a\":1}".getBytes(StandardCharsets.UTF_8));
    missingHeader.headersMap.clear();
    StubResponse missingRes = new StubResponse();
    routeFilter.filter(
        missingHeader,
        missingRes,
        new FilterChain() {
          @Override
          public void next() {}

          @Override
          public void next(KestrelRequest req, KestrelResponse res) {}
        });
    assertEquals(400, missingRes.statusCode());

    // Exceeding maxBodyBytes throws PayloadTooLargeException
    StubRequest tooLarge =
        new StubRequest(
            "POST", "/tenants/t1/orders", "1234567890".getBytes(StandardCharsets.UTF_8));
    assertThrows(
        PayloadTooLargeException.class,
        () ->
            routeFilter.filter(
                tooLarge,
                new StubResponse(),
                new FilterChain() {
                  @Override
                  public void next() {}

                  @Override
                  public void next(KestrelRequest req, KestrelResponse res) {}
                }));

    // Handler failure abandons key
    StubRequest failingReq =
        new StubRequest("POST", "/tenants/t1/orders", "{\"a\":1}".getBytes(StandardCharsets.UTF_8));
    assertThrows(
        IllegalStateException.class,
        () ->
            routeFilter.filter(
                failingReq,
                new StubResponse(),
                new FilterChain() {
                  @Override
                  public void next() {}

                  @Override
                  public void next(KestrelRequest req, KestrelResponse res) {
                    throw new IllegalStateException("boom");
                  }
                }));
    assertTrue(
        store.claim("k1", "other-hash", Duration.ofMinutes(1)) instanceof ClaimResult.Acquired);
  }

  private static final class StubRequest implements KestrelRequest {
    private final String method;
    private final String path;
    private final byte[] body;
    final Map<String, List<String>> headersMap = new LinkedHashMap<>();

    StubRequest(String method, String path, byte[] body) {
      this.method = method;
      this.path = path;
      this.body = body;
      this.headersMap.put("Idempotency-Key", List.of("k1"));
    }

    @Override
    public Optional<String> pathParam(String name) {
      return Optional.of("42");
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> Optional<T> pathParam(String name, Class<T> type) {
      return Optional.of((T) Integer.valueOf(42));
    }

    @Override
    public Optional<String> queryParam(String name) {
      return Optional.of("true");
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> Optional<T> queryParam(String name, Class<T> type) {
      return Optional.of((T) Boolean.TRUE);
    }

    @Override
    public List<String> queryParams(String name) {
      return List.of("a", "b");
    }

    @Override
    public InputStream inputStream() {
      return new ByteArrayInputStream(body);
    }

    @Override
    public <T> T body(MediaReader<T> reader) {
      return reader.read(inputStream());
    }

    @Override
    public String body() {
      return new String(body, StandardCharsets.UTF_8);
    }

    @Override
    public Optional<String> header(String name) {
      List<String> values = headersMap.get(name);
      return values == null || values.isEmpty() ? Optional.empty() : Optional.of(values.getFirst());
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> Optional<T> header(String name, Class<T> type) {
      return Optional.of((T) Integer.valueOf(1));
    }

    @Override
    public List<String> headers(String name) {
      return List.of("v1");
    }

    @Override
    public Map<String, List<String>> headers() {
      return headersMap;
    }

    @Override
    public Optional<String> cookie(String name) {
      return Optional.of("c1");
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> Optional<T> cookie(String name, Class<T> type) {
      return Optional.of((T) Integer.valueOf(9));
    }

    @Override
    public Map<String, List<String>> cookies() {
      return Map.of("session", List.of("c1"));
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
      return "http://localhost" + path + "?verbose=true";
    }

    @Override
    public Optional<String> remoteAddress() {
      return Optional.of("127.0.0.1");
    }

    @Override
    public String traceId() {
      return "trace-123";
    }

    @Override
    public Optional<TraceContext> traceContext() {
      return Optional.of(new TraceContext("trace-123", "span-1", null));
    }
  }

  private static final class StubResponse implements KestrelResponse {
    private int statusCode = 200;
    private final Map<String, String> headers = new LinkedHashMap<>();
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
            throw new IOException("simulated failure");
          }

          @Override
          public void write(byte[] b, int off, int len) throws IOException {
            throw new IOException("simulated failure");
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
