package io.kestrel.perf.audit;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalDouble;

import org.jspecify.annotations.Nullable;

/**
 * CLI tool consuming JFR and Gatling outputs to print a Kestrel Performance Score and guardrails.
 */
public final class PerformanceAuditCli {

  private PerformanceAuditCli() {}

  /**
   * CLI entry point.
   *
   * @param args Command-line arguments.
   */
  public static void main(String[] args) {
    int exitCode = run(args, System.out, System.err);
    if (exitCode != 0) {
      System.exit(exitCode);
    }
  }

  /**
   * Executes the audit CLI and returns an exit code ({@code 0} pass, {@code 2} guardrail failure,
   * {@code 1} usage/IO error).
   *
   * @param args Command-line arguments.
   * @param out Standard output stream.
   * @param err Standard error stream.
   * @return Process exit code.
   */
  public static int run(String[] args, PrintStream out, PrintStream err) {
    CliOptions options;
    try {
      options = parseArgs(args);
    } catch (IllegalArgumentException e) {
      err.println("ERROR: " + e.getMessage());
      return 1;
    }

    try {
      JfrAuditReport jfr =
          JfrAuditAnalyzer.analyze(java.util.Objects.requireNonNull(options.jfrPath));
      Optional<GatlingSummary> gatling =
          options.gatlingLogPath != null
              ? Optional.of(GatlingLogParser.parse(options.gatlingLogPath))
              : Optional.empty();
      PerformanceScore score =
          PerformanceScorer.score(jfr, gatling, options.ttfrMs, options.rssMb, options.thresholds);
      printReport(out, jfr, gatling, score);
      if (options.jsonOutPath != null) {
        writeJson(options.jsonOutPath, jfr, gatling, score);
      }
      if (options.failOnRegression && !score.passed()) {
        err.println("PERFORMANCE GUARDRAIL FAILED: " + String.join("; ", score.violations()));
        return 2;
      }
      return 0;
    } catch (IOException e) {
      err.println("ERROR: Failed to analyze audit inputs: " + e.getMessage());
      return 1;
    }
  }

  private static CliOptions parseArgs(String[] args) {
    CliOptions opts = new CliOptions();
    ThresholdBuilder thresholds = new ThresholdBuilder();

    for (int i = 0; i < args.length; i++) {
      String arg = args[i];
      switch (arg) {
        case "--jfr" -> opts.jfrPath = Path.of(requireValue(args, ++i, arg));
        case "--gatling-log" -> opts.gatlingLogPath = Path.of(requireValue(args, ++i, arg));
        case "--json-out" -> opts.jsonOutPath = Path.of(requireValue(args, ++i, arg));
        case "--ttfr-ms" ->
            opts.ttfrMs = OptionalDouble.of(Double.parseDouble(requireValue(args, ++i, arg)));
        case "--rss-mb" ->
            opts.rssMb = OptionalDouble.of(Double.parseDouble(requireValue(args, ++i, arg)));
        case "--fail-on-regression" -> opts.failOnRegression = true;
        default -> i = parseThresholdArg(args, i, arg, thresholds);
      }
    }
    if (opts.jfrPath == null) {
      throw new IllegalArgumentException("--jfr <path> is required");
    }
    opts.thresholds = thresholds.build();
    return opts;
  }

  private static int parseThresholdArg(
      String[] args, int index, String arg, ThresholdBuilder thresholds) {
    int next = index + 1;
    switch (arg) {
      case "--max-error-rate" ->
          thresholds.maxErrorRate = Double.parseDouble(requireValue(args, next, arg));
      case "--max-p99-ms" -> thresholds.maxP99 = Double.parseDouble(requireValue(args, next, arg));
      case "--min-rps" -> thresholds.minRps = Double.parseDouble(requireValue(args, next, arg));
      case "--max-pinned-20ms" ->
          thresholds.maxPinned = Long.parseLong(requireValue(args, next, arg));
      case "--max-gc-pause-ms" ->
          thresholds.maxGcPause = Double.parseDouble(requireValue(args, next, arg));
      case "--min-score" -> thresholds.minScore = Double.parseDouble(requireValue(args, next, arg));
      default -> throw new IllegalArgumentException("Unknown option: " + arg);
    }
    return next;
  }

  private static String requireValue(String[] args, int index, String flag) {
    if (index >= args.length) {
      throw new IllegalArgumentException("Missing value for " + flag);
    }
    return args[index];
  }

  private static void printReport(
      PrintStream out,
      JfrAuditReport jfr,
      Optional<GatlingSummary> gatling,
      PerformanceScore score) {
    out.printf(
        Locale.ROOT,
        "=== Kestrel Performance Audit (Score: %.1f / 100.0) ===%n",
        score.totalScore());
    out.printf(
        Locale.ROOT,
        "Breakdown: Reliability %.1f/25 | Latency %.1f/25 | Throughput %.1f/20 | Hygiene %.1f/20 |"
            + " Footprint %.1f/10%n",
        score.reliabilityScore(),
        score.latencyScore(),
        score.throughputScore(),
        score.hygieneScore(),
        score.footprintScore());
    gatling.ifPresent(
        g ->
            out.printf(
                Locale.ROOT,
                "Gatling: %d reqs (%d KO, %.2f%% err) | Mean RPS %.2f | Mean %.1f ms | p95 %.1f ms"
                    + " | p99 %.1f ms%n",
                g.totalRequests(),
                g.koRequests(),
                g.errorRatePct(),
                g.meanRps(),
                g.meanLatencyMs(),
                g.p95LatencyMs(),
                g.p99LatencyMs()));
    var vt = jfr.virtualThreads();
    out.printf(
        Locale.ROOT,
        "Virtual Threads: created=%d, pinned=%d (over20ms=%d, max=%.2f ms), parked=%d"
            + " (total=%.2f ms, max=%.2f ms)%n",
        vt.createdCount(),
        vt.pinnedCount(),
        vt.pinnedOver20MsCount(),
        vt.pinnedMaxMs(),
        vt.parkCount(),
        vt.parkTotalMs(),
        vt.parkMaxMs());
    out.printf(
        Locale.ROOT,
        "GC & CPU: gcCount=%d, pauseTotal=%.2f ms, pauseMax=%.2f ms, liveHeapAvg=%.2f MB,"
            + " liveHeapMax=%.2f MB, jvmCpuAvg=%.1f%%, sysCpuAvg=%.1f%%%n",
        jfr.gc().gcCount(),
        jfr.gc().pauseTotalMs(),
        jfr.gc().pauseMaxMs(),
        jfr.gc().liveHeapAvgMb(),
        jfr.gc().liveHeapMaxMb(),
        jfr.cpu().jvmAvgPct(),
        jfr.cpu().systemAvgPct());
    printHotspots(out, jfr);
    out.println(score.passed() ? "Guardrails: PASS" : "Guardrails: FAIL -> " + score.violations());
  }

  private static void printHotspots(PrintStream out, JfrAuditReport jfr) {
    out.printf(
        Locale.ROOT,
        "Allocations: samples=%d, sampledMB=%.2f, threadLocalSamples=%d%n",
        jfr.allocations().sampleCount(),
        jfr.allocations().totalSampledBytes() / (1024.0 * 1024.0),
        jfr.allocations().threadLocalSamples());
    for (var hotspot : jfr.allocations().topAllocations().stream().limit(5).toList()) {
      out.printf(
          Locale.ROOT,
          "  Alloc Hotspot: %s (%d samples, %.2f MB)%n",
          hotspot.className(),
          hotspot.sampleCount(),
          hotspot.totalBytes() / (1024.0 * 1024.0));
    }
    for (var hotspot : jfr.virtualThreads().parkingHotspots().stream().limit(5).toList()) {
      out.printf(
          Locale.ROOT,
          "  Park Hotspot: %s (%d parks, total=%.2f ms, max=%.2f ms)%n",
          hotspot.location(),
          hotspot.count(),
          hotspot.totalDurationMs(),
          hotspot.maxDurationMs());
    }
  }

  private static void writeJson(
      Path outputPath, JfrAuditReport jfr, Optional<GatlingSummary> gatling, PerformanceScore score)
      throws IOException {
    if (outputPath.getParent() != null) {
      Files.createDirectories(outputPath.getParent());
    }
    StringBuilder json = new StringBuilder(512);
    json.append("{\n");
    json.append(String.format(Locale.ROOT, "  \"totalScore\": %.1f,\n", score.totalScore()));
    json.append(String.format(Locale.ROOT, "  \"passed\": %s,\n", score.passed()));
    json.append(
        String.format(Locale.ROOT, "  \"reliabilityScore\": %.1f,\n", score.reliabilityScore()));
    json.append(String.format(Locale.ROOT, "  \"latencyScore\": %.1f,\n", score.latencyScore()));
    json.append(
        String.format(Locale.ROOT, "  \"throughputScore\": %.1f,\n", score.throughputScore()));
    json.append(String.format(Locale.ROOT, "  \"hygieneScore\": %.1f,\n", score.hygieneScore()));
    json.append(
        String.format(Locale.ROOT, "  \"footprintScore\": %.1f,\n", score.footprintScore()));
    json.append(
        String.format(
            Locale.ROOT,
            "  \"virtualThreadsCreated\": %d,\n",
            jfr.virtualThreads().createdCount()));
    json.append(
        String.format(
            Locale.ROOT,
            "  \"pinnedOver20Ms\": %d,\n",
            jfr.virtualThreads().pinnedOver20MsCount()));
    json.append(
        String.format(
            Locale.ROOT,
            "  \"threadLocalSamples\": %d,\n",
            jfr.allocations().threadLocalSamples()));
    json.append(
        String.format(
            Locale.ROOT,
            "  \"meanRps\": %.2f,\n",
            gatling.map(GatlingSummary::meanRps).orElse(0.0)));
    json.append(
        String.format(
            Locale.ROOT,
            "  \"p99LatencyMs\": %.2f\n",
            gatling.map(GatlingSummary::p99LatencyMs).orElse(0.0)));
    json.append("}\n");
    Files.writeString(outputPath, json.toString());
  }

  private static final class CliOptions {
    private @Nullable Path jfrPath;
    private @Nullable Path gatlingLogPath;
    private @Nullable Path jsonOutPath;
    private OptionalDouble ttfrMs = OptionalDouble.empty();
    private OptionalDouble rssMb = OptionalDouble.empty();
    private boolean failOnRegression;
    private RegressionThresholds thresholds = RegressionThresholds.defaults();
  }

  private static final class ThresholdBuilder {
    private final RegressionThresholds defaults = RegressionThresholds.defaults();
    private double maxErrorRate = defaults.maxErrorRatePct();
    private double maxP99 = defaults.maxP99Ms();
    private double minRps = defaults.minMeanRps();
    private long maxPinned = defaults.maxPinnedOver20Ms();
    private double maxGcPause = defaults.maxGcPauseMs();
    private double minScore = defaults.minScore();

    RegressionThresholds build() {
      return new RegressionThresholds(
          maxErrorRate, maxP99, minRps, maxPinned, maxGcPause, minScore);
    }
  }
}
