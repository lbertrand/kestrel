package io.kestrel.logging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.ResourceBundle;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import io.kestrel.Config;
import io.kestrel.Kestrel;
import io.kestrel.TestKestrelFakes.FakeRequest;
import io.kestrel.TestKestrelFakes.FakeResponse;
import io.kestrel.TraceContext;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class AccessLogFilterTest {

  @AfterEach
  void tearDown() {
    KestrelLogging.restoreDefault();
  }

  @Test
  void logsLevelsStatusTraceIdAndRedactsSensitiveHeaders() {
    RecordingLogger logger = new RecordingLogger();
    AccessLogFilter filter =
        AccessLogFilter.builder()
            .excludePrefix("/internal/*")
            .excludePrefix("metrics/")
            .includeHeader("Authorization")
            .includeHeader("X-Custom")
            .logger(logger)
            .build();

    assertThat(filter.excludePrefixes())
        .containsExactly("/observe/health", "/internal", "/metrics");
    assertThat(filter.includeHeaders()).containsExactly("Authorization", "X-Custom");
    assertThat(AccessLogFilter.isSensitiveHeader("Authorization")).isTrue();
    assertThat(AccessLogFilter.isSensitiveHeader("cookie")).isTrue();
    assertThat(AccessLogFilter.isSensitiveHeader("Set-Cookie")).isTrue();
    assertThat(AccessLogFilter.isSensitiveHeader("X-Custom")).isFalse();

    // Excluded prefixes skip logging
    filter.filter(
        new FakeRequest().method("GET").path("/observe/health/ready"),
        new FakeResponse().status(200),
        () -> {});
    assertThat(logger.entries).isEmpty();

    // Non-excluded subpath still logs (/observe/healthy != /observe/health/*)
    FakeRequest healthyReq =
        new FakeRequest()
            .method("GET")
            .path("/observe/healthy")
            .header("Authorization", "Bearer secret")
            .header("X-Custom", "line1\nline2");
    FakeResponse healthyRes = new FakeResponse();
    healthyRes.status(200);
    TraceContext ctx =
        new TraceContext("11112222333344445555666677778888", "aaaabbbbccccdddd", null);
    ctx.run(() -> filter.filter(healthyReq, healthyRes, () -> {}));

    assertThat(logger.entries).hasSize(1);
    LogEntry okEntry = logger.entries.getFirst();
    assertThat(okEntry.level).isEqualTo(System.Logger.Level.INFO);
    assertThat(okEntry.message)
        .contains("method=GET")
        .contains("path=/observe/healthy")
        .contains("status=200")
        .contains("durationMs=")
        .contains("traceId=11112222333344445555666677778888")
        .contains("Authorization=[REDACTED]")
        .contains("X-Custom=line1 line2")
        .doesNotContain("Bearer secret");

    // 4xx logs WARNING
    FakeResponse notFoundRes = new FakeResponse();
    notFoundRes.status(404);
    filter.filter(new FakeRequest().method("POST").path("/items"), notFoundRes, () -> {});
    assertThat(logger.entries.get(1).level).isEqualTo(System.Logger.Level.WARNING);

    // Uncaught exception logs ERROR with status 500 and rethrows
    FakeRequest boomReq = new FakeRequest().method("DELETE").path("/items/1");
    FakeResponse boomRes = new FakeResponse();
    assertThatThrownBy(
            () ->
                filter.filter(
                    boomReq,
                    boomRes,
                    () -> {
                      throw new IllegalStateException("boom");
                    }))
        .isInstanceOf(IllegalStateException.class);
    LogEntry errorEntry = logger.entries.get(2);
    assertThat(errorEntry.level).isEqualTo(System.Logger.Level.ERROR);
    assertThat(errorEntry.message).contains("status=500");
    assertThat(errorEntry.thrown).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void clearExcludedPrefixesAllowsHealthLoggingAndValidatesBuilderInputs() {
    RecordingLogger logger = new RecordingLogger();
    AccessLogFilter filter =
        AccessLogFilter.builder().clearExcludedPrefixes().logger(logger).build();
    assertThat(filter.excludePrefixes()).isEmpty();

    filter.filter(
        new FakeRequest().method("GET").path("/observe/health"), new FakeResponse(), () -> {});
    assertThat(logger.entries).hasSize(1);

    assertThatThrownBy(() -> AccessLogFilter.builder().excludePrefix("   "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> AccessLogFilter.builder().includeHeader("   "))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void configuresJsonLoggingAndAccessLogFromConfigOnRealServer() throws Exception {
    Config config =
        Config.fromMap(
            Map.of(KestrelLogging.FORMAT_KEY, "json", KestrelLogging.ACCESS_LOG_KEY, "true"));
    Kestrel server =
        Kestrel.create()
            .config(config)
            .port(0)
            .routes(r -> r.get("/ping", (req, res) -> res.ok("pong:" + req.traceId())))
            .start();
    try {
      assertThat(KestrelLogging.isJsonEnabled()).isTrue();
      try (HttpClient client = HttpClient.newHttpClient()) {
        HttpResponse<String> response =
            client.send(
                HttpRequest.newBuilder(
                        URI.create("http://localhost:" + server.actualPort() + "/ping"))
                    .GET()
                    .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).startsWith("pong:");
      }
    } finally {
      server.stop();
      KestrelLogging.restoreDefault();
    }
  }

  @Test
  void logsMapped404StatusInsteadOf500OnLiveServer() throws Exception {
    RecordingLogger logger = new RecordingLogger();
    Kestrel server =
        Kestrel.create()
            .port(0)
            .exceptionMapper(io.kestrel.ProblemDetailMapper.defaults())
            .filter(AccessLogFilter.builder().logger(logger).build())
            .routes(
                r ->
                    r.get(
                        "/missing",
                        (req, res) -> {
                          throw new io.kestrel.exception.EntityNotFoundException("not here");
                        }))
            .start();
    try (HttpClient client = HttpClient.newHttpClient()) {
      HttpResponse<String> response =
          client.send(
              HttpRequest.newBuilder(
                      URI.create("http://localhost:" + server.actualPort() + "/missing"))
                  .GET()
                  .build(),
              HttpResponse.BodyHandlers.ofString());
      assertThat(response.statusCode()).isEqualTo(404);
      LogEntry entry = logger.awaitEntry(Duration.ofSeconds(5));
      assertThat(entry.level()).isEqualTo(System.Logger.Level.WARNING);
      assertThat(entry.message()).contains("status=404");
      assertThat(entry.thrown()).isNull();
    } finally {
      server.stop();
    }
  }

  private record LogEntry(System.Logger.Level level, String message, @Nullable Throwable thrown) {}

  private static final class RecordingLogger implements System.Logger {
    private final List<LogEntry> entries = new CopyOnWriteArrayList<>();
    private final BlockingQueue<LogEntry> queue = new LinkedBlockingQueue<>();

    LogEntry awaitEntry(Duration timeout) throws InterruptedException {
      LogEntry entry = queue.poll(timeout.toMillis(), TimeUnit.MILLISECONDS);
      assertThat(entry).as("expected access log entry within %s", timeout).isNotNull();
      return entry;
    }

    @Override
    public String getName() {
      return AccessLogFilter.LOGGER_NAME;
    }

    @Override
    public boolean isLoggable(Level level) {
      return true;
    }

    @Override
    public void log(Level level, ResourceBundle bundle, String msg, Throwable thrown) {
      LogEntry entry = new LogEntry(level, msg, thrown);
      entries.add(entry);
      queue.add(entry);
    }

    @Override
    public void log(Level level, ResourceBundle bundle, String format, Object... params) {
      LogEntry entry = new LogEntry(level, format, null);
      entries.add(entry);
      queue.add(entry);
    }
  }
}
