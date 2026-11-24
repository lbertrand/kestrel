package io.kestrel.perf.audit;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses Gatling console summary tables into {@link GatlingSummary}. */
public final class GatlingLogParser {

  private static final Pattern REQUEST_COUNT_PATTERN =
      Pattern.compile(
          "request count\\s*\\|\\s*([\\d,]+)\\s*\\|\\s*([\\d,-]+)\\s*\\|\\s*([\\d,-]+)");
  private static final Pattern MAX_RT_PATTERN =
      Pattern.compile("max response time \\(ms\\)\\s*\\|\\s*([\\d,.-]+)");
  private static final Pattern MEAN_RT_PATTERN =
      Pattern.compile("mean response time \\(ms\\)\\s*\\|\\s*([\\d,.-]+)");
  private static final Pattern P95_RT_PATTERN =
      Pattern.compile("response time 95th percentile \\(ms\\)\\s*\\|\\s*([\\d,.-]+)");
  private static final Pattern P99_RT_PATTERN =
      Pattern.compile("response time 99th percentile \\(ms\\)\\s*\\|\\s*([\\d,.-]+)");
  private static final Pattern MEAN_RPS_PATTERN =
      Pattern.compile("mean throughput \\(rps\\)\\s*\\|\\s*([\\d,.-]+)");

  private GatlingLogParser() {}

  /**
   * Reads and parses a Gatling console output log file.
   *
   * @param logFile Path to the Gatling console log.
   * @return Parsed {@link GatlingSummary}.
   * @throws IOException if the file cannot be read.
   */
  public static GatlingSummary parse(Path logFile) throws IOException {
    Objects.requireNonNull(logFile, "logFile must not be null");
    return parseContent(Files.readString(logFile));
  }

  /**
   * Parses Gatling console output text.
   *
   * @param content Console output text.
   * @return Parsed {@link GatlingSummary}.
   */
  public static GatlingSummary parseContent(String content) {
    Objects.requireNonNull(content, "content must not be null");
    long total = 0;
    long ok = 0;
    long ko = 0;
    Matcher countMatcher = REQUEST_COUNT_PATTERN.matcher(content);
    while (countMatcher.find()) {
      total = parseLong(countMatcher.group(1));
      ok = parseLong(countMatcher.group(2));
      ko = parseLong(countMatcher.group(3));
    }
    return new GatlingSummary(
        total,
        ok,
        ko,
        lastDouble(MEAN_RPS_PATTERN, content),
        lastDouble(MEAN_RT_PATTERN, content),
        lastDouble(P95_RT_PATTERN, content),
        lastDouble(P99_RT_PATTERN, content),
        lastDouble(MAX_RT_PATTERN, content));
  }

  private static double lastDouble(Pattern pattern, String content) {
    Matcher matcher = pattern.matcher(content);
    double value = 0.0;
    while (matcher.find()) {
      value = parseDouble(matcher.group(1));
    }
    return value;
  }

  private static long parseLong(String raw) {
    String cleaned = raw.replace(",", "").trim();
    if (cleaned.isEmpty() || "-".equals(cleaned)) {
      return 0L;
    }
    return Long.parseLong(cleaned);
  }

  private static double parseDouble(String raw) {
    String cleaned = raw.replace(",", "").trim();
    if (cleaned.isEmpty() || "-".equals(cleaned)) {
      return 0.0;
    }
    return Double.parseDouble(cleaned);
  }
}
