package io.kestrel.logging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.ResourceBundle;

import io.kestrel.Config;
import io.kestrel.Kestrel;
import io.kestrel.KestrelRequest;
import io.kestrel.KestrelResponse;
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
    KestrelRequest healthReq = mockRequest("GET", "/observe/health/ready", Map.of());
    KestrelResponse healthRes = mockResponse(200);
    filter.filter(healthReq, healthRes, () -> {});
    assertThat(logger.entries).isEmpty();

    // Non-excluded subpath still logs (/observe/healthy != /observe/health/*)
    KestrelRequest healthyReq =
        mockRequest(
            "GET",
            "/observe/healthy",
            Map.of("Authorization", "Bearer secret", "X-Custom", "line1\nline2"));
    KestrelResponse healthyRes = mockResponse(200);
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
    KestrelRequest notFoundReq = mockRequest("POST", "/items", Map.of());
    filter.filter(notFoundReq, mockResponse(404), () -> {});
    assertThat(logger.entries.get(1).level).isEqualTo(System.Logger.Level.WARNING);

    // Uncaught exception logs ERROR with status 500 and rethrows
    KestrelRequest boomReq = mockRequest("DELETE", "/items/1", Map.of());
    assertThatThrownBy(
            () ->
                filter.filter(
                    boomReq,
                    mockResponse(200),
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

    filter.filter(mockRequest("GET", "/observe/health", Map.of()), mockResponse(200), () -> {});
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

  private static KestrelRequest mockRequest(
      String method, String path, Map<String, String> headers) {
    KestrelRequest req = mock(KestrelRequest.class);
    when(req.method()).thenReturn(method);
    when(req.path()).thenReturn(path);
    headers.forEach((k, v) -> when(req.header(k)).thenReturn(Optional.of(v)));
    return req;
  }

  private static KestrelResponse mockResponse(int statusCode) {
    KestrelResponse res = mock(KestrelResponse.class);
    when(res.statusCode()).thenReturn(statusCode);
    return res;
  }

  private record LogEntry(System.Logger.Level level, String message, @Nullable Throwable thrown) {}

  private static final class RecordingLogger implements System.Logger {
    private final List<LogEntry> entries = new ArrayList<>();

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
      entries.add(new LogEntry(level, msg, thrown));
    }

    @Override
    public void log(Level level, ResourceBundle bundle, String format, Object... params) {
      entries.add(new LogEntry(level, format, null));
    }
  }
}
