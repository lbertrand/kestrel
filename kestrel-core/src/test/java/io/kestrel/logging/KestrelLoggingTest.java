package io.kestrel.logging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;
import java.util.logging.StreamHandler;

import io.kestrel.Config;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class KestrelLoggingTest {

  @AfterEach
  void tearDown() {
    KestrelLogging.restoreDefault();
  }

  @Test
  void enablesJsonIdempotentlyAndRestoresPreviousFormatters() {
    Logger root = Logger.getLogger("");
    Handler targetHandler = null;
    Formatter original = null;
    for (Handler handler : root.getHandlers()) {
      if (handler.getFormatter() != null) {
        targetHandler = handler;
        original = handler.getFormatter();
        break;
      }
    }

    KestrelLogging.enableJson();
    assertThat(KestrelLogging.isJsonEnabled()).isTrue();

    // Calling enableJson again keeps original non-JSON formatter preserved
    KestrelLogging.enableJson(new JsonLogFormatter(true));
    assertThat(KestrelLogging.isJsonEnabled()).isTrue();
    for (Handler handler : root.getHandlers()) {
      if (handler.getFormatter() != null) {
        assertThat(handler.getFormatter()).isInstanceOf(JsonLogFormatter.class);
        assertThat(((JsonLogFormatter) handler.getFormatter()).includeEmptyTraceId()).isTrue();
      }
    }

    KestrelLogging.restoreDefault();
    assertThat(KestrelLogging.isJsonEnabled()).isFalse();
    if (targetHandler != null && original != null) {
      assertThat(targetHandler.getFormatter()).isSameAs(original);
    }
  }

  @Test
  void restoresDirectJsonHandlerEvenWithoutPriorEntry() {
    Handler customHandler =
        new StreamHandler() {
          @Override
          public synchronized void publish(LogRecord record) {}
        };
    customHandler.setFormatter(new JsonLogFormatter());
    Logger root = Logger.getLogger("");
    root.addHandler(customHandler);
    try {
      assertThat(KestrelLogging.isJsonEnabled()).isFalse(); // Other handlers still default
      KestrelLogging.restoreDefault();
      assertThat(customHandler.getFormatter()).isInstanceOf(SimpleFormatter.class);
    } finally {
      root.removeHandler(customHandler);
    }
  }

  @Test
  void configuresFromConfigAndValidatesFormatValues() {
    KestrelLogging.configure(Config.fromMap(Map.of()));
    assertThat(KestrelLogging.isJsonEnabled()).isFalse();

    KestrelLogging.configure(Config.fromMap(Map.of(KestrelLogging.FORMAT_KEY, "  ")));
    assertThat(KestrelLogging.isJsonEnabled()).isFalse();

    KestrelLogging.configure(Config.fromMap(Map.of(KestrelLogging.FORMAT_KEY, " JSON ")));
    assertThat(KestrelLogging.isJsonEnabled()).isTrue();

    KestrelLogging.configure(Config.fromMap(Map.of(KestrelLogging.FORMAT_KEY, "text")));
    assertThat(KestrelLogging.isJsonEnabled()).isFalse();

    assertThatThrownBy(
            () ->
                KestrelLogging.configure(Config.fromMap(Map.of(KestrelLogging.FORMAT_KEY, "xml"))))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Unsupported kestrel.logging.format");

    assertThat(KestrelLogging.isAccessLogEnabled(Config.fromMap(Map.of()))).isFalse();
    assertThat(
            KestrelLogging.isAccessLogEnabled(
                Config.fromMap(Map.of(KestrelLogging.ACCESS_LOG_KEY, "true"))))
        .isTrue();
  }

  @Test
  void ignoresNullFormatterSentinelHandlersLikeHelidonKeepLoggingActiveHandler() {
    Handler sentinel =
        new Handler() {
          @Override
          public void publish(LogRecord record) {}

          @Override
          public void flush() {}

          @Override
          public void close() {}
        };
    Logger root = Logger.getLogger("");
    KestrelLogging.enableJson();
    root.addHandler(sentinel);
    try {
      assertThat(sentinel.getFormatter()).isNull();
      assertThat(KestrelLogging.isJsonEnabled()).isTrue();

      KestrelLogging.enableJson();
      assertThat(sentinel.getFormatter()).isNull();
      assertThat(KestrelLogging.isJsonEnabled()).isTrue();

      KestrelLogging.restoreDefault();
      assertThat(sentinel.getFormatter()).isNull();
      assertThat(KestrelLogging.isJsonEnabled()).isFalse();
    } finally {
      root.removeHandler(sentinel);
    }
  }

  @Test
  void enableJsonAndRestoreDefaultReleaseLockAcrossThreads() throws Exception {
    try {
      KestrelLogging.enableJson();
      assertThat(KestrelLogging.isJsonEnabled()).isTrue();
      Thread t = Thread.ofVirtual().start(KestrelLogging::restoreDefault);
      t.join(2_000);
      assertThat(t.isAlive()).isFalse();
      assertThat(KestrelLogging.isJsonEnabled()).isFalse();
    } finally {
      KestrelLogging.restoreDefault();
    }
  }
}
