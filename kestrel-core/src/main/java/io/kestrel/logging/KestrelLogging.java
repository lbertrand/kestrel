package io.kestrel.logging;

import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

import io.kestrel.Config;

/**
 * Configures Kestrel's root {@code java.util.logging} handlers for cloud-native structured JSON
 * logging and resolves logging configuration keys.
 */
public final class KestrelLogging {

  /** Configuration key selecting {@code json} or {@code text} log formatting. */
  public static final String FORMAT_KEY = "kestrel.logging.format";

  /** Configuration key enabling the built-in {@link AccessLogFilter}. */
  public static final String ACCESS_LOG_KEY = "kestrel.logging.access-log";

  /** Log format value enabling {@link JsonLogFormatter}. */
  public static final String FORMAT_JSON = "json";

  /** Log format value restoring plain-text JUL formatting. */
  public static final String FORMAT_TEXT = "text";

  private static final ReentrantLock LOCK = new ReentrantLock();
  private static final ConcurrentHashMap<Handler, Formatter> PREVIOUS_FORMATTERS =
      new ConcurrentHashMap<>();
  private static final JsonLogFormatter DEFAULT_JSON_FORMATTER = new JsonLogFormatter();

  private KestrelLogging() {}

  /** Installs {@link JsonLogFormatter} on all root JUL handlers cleanly and idempotently. */
  public static void enableJson() {
    enableJson(DEFAULT_JSON_FORMATTER);
  }

  /**
   * Installs the supplied {@link JsonLogFormatter} on all root JUL handlers cleanly and
   * idempotently.
   *
   * @param formatter The formatter instance to install.
   */
  public static void enableJson(JsonLogFormatter formatter) {
    Objects.requireNonNull(formatter, "formatter must not be null");
    LOCK.lock();
    try {
      for (Handler handler : Logger.getLogger("").getHandlers()) {
        Formatter current = handler.getFormatter();
        if (current == null) {
          continue;
        }
        if (!(current instanceof JsonLogFormatter)) {
          PREVIOUS_FORMATTERS.putIfAbsent(handler, current);
        }
        handler.setFormatter(formatter);
      }
    } finally {
      LOCK.unlock();
    }
  }

  /** Restores the original formatters on all root JUL handlers (primarily for tests). */
  public static void restoreDefault() {
    LOCK.lock();
    try {
      for (Handler handler : Logger.getLogger("").getHandlers()) {
        Formatter previous = PREVIOUS_FORMATTERS.remove(handler);
        if (previous != null) {
          handler.setFormatter(previous);
        } else if (handler.getFormatter() instanceof JsonLogFormatter) {
          handler.setFormatter(new SimpleFormatter());
        }
      }
      PREVIOUS_FORMATTERS.clear();
    } finally {
      LOCK.unlock();
    }
  }

  /**
   * Returns whether all root JUL handlers currently use {@link JsonLogFormatter}.
   *
   * @return {@code true} when at least one root handler exists and all use {@link
   *     JsonLogFormatter}.
   */
  public static boolean isJsonEnabled() {
    LOCK.lock();
    try {
      Handler[] handlers = Logger.getLogger("").getHandlers();
      boolean foundFormattingHandler = false;
      for (Handler handler : handlers) {
        Formatter current = handler.getFormatter();
        if (current == null) {
          continue;
        }
        foundFormattingHandler = true;
        if (!(current instanceof JsonLogFormatter)) {
          return false;
        }
      }
      return foundFormattingHandler;
    } finally {
      LOCK.unlock();
    }
  }

  /**
   * Applies {@link #FORMAT_KEY} from {@code config} when present ({@code json} or {@code text}).
   *
   * @param config The resolved Kestrel configuration.
   */
  public static void configure(Config config) {
    Objects.requireNonNull(config, "config must not be null");
    config
        .getString(FORMAT_KEY)
        .map(value -> value.trim().toLowerCase(Locale.ROOT))
        .filter(value -> !value.isEmpty())
        .ifPresent(
            format -> {
              switch (format) {
                case FORMAT_JSON -> enableJson();
                case FORMAT_TEXT -> restoreDefault();
                default ->
                    throw new IllegalArgumentException(
                        "Unsupported "
                            + FORMAT_KEY
                            + " value '"
                            + format
                            + "' (expected 'json' or 'text')");
              }
            });
  }

  /**
   * Returns whether HTTP access logging is enabled via {@link #ACCESS_LOG_KEY}.
   *
   * @param config The resolved Kestrel configuration.
   * @return {@code true} if {@code kestrel.logging.access-log} is {@code true}.
   */
  public static boolean isAccessLogEnabled(Config config) {
    Objects.requireNonNull(config, "config must not be null");
    return config.getBoolean(ACCESS_LOG_KEY).orElse(false);
  }
}
