package io.kestrel.logging;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import java.util.logging.LogRecord;

import io.kestrel.TraceContext;

import org.junit.jupiter.api.Test;

class JsonLogFormatterTest {

  @Test
  void formatsAllLevelsLoggerThreadAndMessage() {
    JsonLogFormatter formatter = new JsonLogFormatter();
    assertThat(formatter.includeEmptyTraceId()).isFalse();

    assertLevel(formatter, Level.SEVERE, "ERROR");
    assertLevel(formatter, Level.WARNING, "WARN");
    assertLevel(formatter, Level.INFO, "INFO");
    assertLevel(formatter, Level.CONFIG, "DEBUG");
    assertLevel(formatter, Level.FINE, "DEBUG");
    assertLevel(formatter, Level.FINER, "TRACE");
    assertLevel(formatter, Level.FINEST, "TRACE");
    assertLevel(formatter, new CustomLowLevel("CUSTOM", 100), "CUSTOM");

    LogRecord record = new LogRecord(Level.INFO, "Hello {0}");
    record.setInstant(Instant.parse("2026-11-28T10:00:00Z"));
    record.setLoggerName("io.kestrel.test");
    record.setParameters(new Object[] {"world"});

    String formatted = formatter.format(record);
    assertThat(formatted).endsWith("\n");
    assertThat(formatted.substring(0, formatted.length() - 1)).doesNotContain("\n");
    assertThat(formatted)
        .contains("\"ts\":\"2026-11-28T10:00:00Z\"")
        .contains("\"level\":\"INFO\"")
        .contains("\"logger\":\"io.kestrel.test\"")
        .contains("\"thread\":\"" + Thread.currentThread().getName() + "\"")
        .contains("\"msg\":\"Hello world\"")
        .doesNotContain("\"traceId\"")
        .doesNotContain("\"error\"")
        .doesNotContain("\"stack\"");
  }

  @Test
  void includesTraceIdWhenBoundOrWhenIncludeEmptyTraceIdEnabled() {
    JsonLogFormatter defaultFormatter = new JsonLogFormatter();
    JsonLogFormatter verboseFormatter = new JsonLogFormatter(true);
    assertThat(verboseFormatter.includeEmptyTraceId()).isTrue();

    LogRecord record = new LogRecord(Level.INFO, "ping");
    record.setLoggerName(null);

    assertThat(defaultFormatter.format(record)).doesNotContain("\"traceId\"");
    assertThat(verboseFormatter.format(record))
        .contains("\"logger\":\"\"")
        .contains("\"traceId\":\"none\"");

    TraceContext ctx =
        new TraceContext("4bf92f3577b34da6a3ce929d0e0e4736", "00f067aa0ba902b7", null);
    ctx.run(
        () -> {
          String json = defaultFormatter.format(record);
          assertThat(json).contains("\"traceId\":\"4bf92f3577b34da6a3ce929d0e0e4736\"");
        });
  }

  @Test
  void handlesUnnamedVirtualThreadAndEscapesSpecialCharacters() throws InterruptedException {
    JsonLogFormatter formatter = new JsonLogFormatter();
    LogRecord record =
        new LogRecord(
            Level.INFO, "quote=\" backslash=\\ bs=\b ff=\f nl=\n cr=\r tab=\t ctrl=\u0007");
    record.setLoggerName("io.kestrel.escape");

    AtomicReference<String> out = new AtomicReference<>();
    Thread vt = Thread.ofVirtual().unstarted(() -> out.set(formatter.format(record)));
    vt.start();
    vt.join();

    String json = out.get();
    assertThat(json).contains("\"thread\":\"virtual-");
    assertThat(json)
        .contains(
            "\"msg\":\"quote=\\\" backslash=\\\\ bs=\\b ff=\\f nl=\\n cr=\\r tab=\\t ctrl=\\u0007\"");
  }

  @Test
  void handlesNullMessageMalformedPatternAndThrowableWithOrWithoutMessage() {
    JsonLogFormatter formatter = new JsonLogFormatter();

    LogRecord nullMsg = new LogRecord(Level.INFO, null);
    assertThat(formatter.format(nullMsg)).contains("\"msg\":\"\"");

    LogRecord malformed = new LogRecord(Level.INFO, "bad {pattern} here");
    malformed.setParameters(new Object[] {"arg"});
    assertThat(formatter.format(malformed)).contains("\"msg\":\"bad {pattern} here\"");

    LogRecord withMessageError = new LogRecord(Level.SEVERE, "boom");
    withMessageError.setThrown(new IllegalStateException("broken\nline"));
    String jsonWithMsg = formatter.format(withMessageError);
    assertThat(jsonWithMsg)
        .contains("\"error\":\"java.lang.IllegalStateException: broken\\nline\"")
        .contains("\"stack\":\"java.lang.IllegalStateException: broken\\nline");

    LogRecord withoutMessageError = new LogRecord(Level.SEVERE, "boom");
    withoutMessageError.setThrown(new IllegalArgumentException());
    String jsonWithoutMsg = formatter.format(withoutMessageError);
    assertThat(jsonWithoutMsg)
        .contains("\"error\":\"java.lang.IllegalArgumentException\"")
        .contains("\"stack\":\"java.lang.IllegalArgumentException");
  }

  private static void assertLevel(JsonLogFormatter formatter, Level level, String expected) {
    LogRecord record = new LogRecord(level, "msg");
    assertThat(formatter.format(record)).contains("\"level\":\"" + expected + "\"");
  }

  private static final class CustomLowLevel extends Level {
    CustomLowLevel(String name, int value) {
      super(name, value);
    }
  }
}
