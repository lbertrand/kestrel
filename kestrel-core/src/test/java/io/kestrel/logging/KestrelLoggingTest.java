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
    Formatter original =
        root.getHandlers().length > 0 ? root.getHandlers()[0].getFormatter() : null;

    KestrelLogging.enableJson();
    assertThat(KestrelLogging.isJsonEnabled()).isTrue();

    // Calling enableJson again keeps original non-JSON formatter preserved
    KestrelLogging.enableJson(new JsonLogFormatter(true));
    assertThat(KestrelLogging.isJsonEnabled()).isTrue();
    for (Handler handler : root.getHandlers()) {
      assertThat(handler.getFormatter()).isInstanceOf(JsonLogFormatter.class);
      assertThat(((JsonLogFormatter) handler.getFormatter()).includeEmptyTraceId()).isTrue();
    }

    KestrelLogging.restoreDefault();
    assertThat(KestrelLogging.isJsonEnabled()).isFalse();
    if (original != null && root.getHandlers().length > 0) {
      assertThat(root.getHandlers()[0].getFormatter()).isSameAs(original);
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
}
