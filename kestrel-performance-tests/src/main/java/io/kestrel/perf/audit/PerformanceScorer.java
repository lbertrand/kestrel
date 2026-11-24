package io.kestrel.perf.audit;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;

/** Computes the composite Kestrel Performance Score and checks regression guardrails. */
public final class PerformanceScorer {

  private PerformanceScorer() {}

  /**
   * Scores a JFR recording and optional Gatling/startup/RSS measurements against thresholds.
   *
   * @param jfr Parsed JFR audit report.
   * @param gatling Optional Gatling summary.
   * @param ttfrMs Optional time-to-first-request in milliseconds.
   * @param rssMb Optional resident set size in megabytes.
   * @param thresholds Guardrail thresholds.
   * @return Computed {@link PerformanceScore}.
   */
  public static PerformanceScore score(
      JfrAuditReport jfr,
      Optional<GatlingSummary> gatling,
      OptionalDouble ttfrMs,
      OptionalDouble rssMb,
      RegressionThresholds thresholds) {
    Objects.requireNonNull(jfr, "jfr must not be null");
    Objects.requireNonNull(gatling, "gatling must not be null");
    Objects.requireNonNull(ttfrMs, "ttfrMs must not be null");
    Objects.requireNonNull(rssMb, "rssMb must not be null");
    Objects.requireNonNull(thresholds, "thresholds must not be null");

    double reliability = computeReliability(gatling);
    double latency = computeLatency(gatling);
    double throughput = computeThroughput(gatling);
    double hygiene = computeHygiene(jfr);
    double footprint = computeFootprint(jfr, ttfrMs, rssMb);
    double total = clamp(reliability + latency + throughput + hygiene + footprint, 0.0, 100.0);

    List<String> violations = collectViolations(jfr, gatling, thresholds, total);
    return new PerformanceScore(
        round1(total),
        round1(reliability),
        round1(latency),
        round1(throughput),
        round1(hygiene),
        round1(footprint),
        List.copyOf(violations));
  }

  private static double computeReliability(Optional<GatlingSummary> gatling) {
    if (gatling.isEmpty()) {
      return 25.0;
    }
    double errorPct = gatling.get().errorRatePct();
    return clamp(25.0 - errorPct * 5.0, 0.0, 25.0);
  }

  private static double computeLatency(Optional<GatlingSummary> gatling) {
    if (gatling.isEmpty()) {
      return 25.0;
    }
    double p99 = gatling.get().p99LatencyMs();
    if (p99 <= 5.0) {
      return 25.0;
    }
    return clamp(25.0 * (1.0 - (p99 - 5.0) / 195.0), 0.0, 25.0);
  }

  private static double computeThroughput(Optional<GatlingSummary> gatling) {
    if (gatling.isEmpty()) {
      return 20.0;
    }
    GatlingSummary summary = gatling.get();
    double raw = clamp((summary.meanRps() / 1000.0) * 20.0, 0.0, 20.0);
    return summary.meanLatencyMs() < 50.0 ? raw : raw * 0.5;
  }

  private static double computeHygiene(JfrAuditReport jfr) {
    double score = 20.0;
    long pinned = jfr.virtualThreads().pinnedOver20MsCount();
    score -= Math.min(10.0, pinned * 5.0);
    if (jfr.allocations().threadLocalSamples() > 100) {
      score -= 5.0;
    }
    if (jfr.gc().pauseMaxMs() > 50.0) {
      score -= 5.0;
    }
    return clamp(score, 0.0, 20.0);
  }

  private static double computeFootprint(
      JfrAuditReport jfr, OptionalDouble ttfrMs, OptionalDouble rssMb) {
    if (ttfrMs.isEmpty() && rssMb.isEmpty()) {
      double heapMax = jfr.gc().liveHeapMaxMb();
      if (heapMax <= 64.0) {
        return 10.0;
      }
      return clamp(10.0 * (1.0 - (heapMax - 64.0) / 192.0), 0.0, 10.0);
    }
    double startupScore = 5.0;
    if (ttfrMs.isPresent()) {
      double ttfr = ttfrMs.getAsDouble();
      startupScore = ttfr <= 350.0 ? 5.0 : clamp(5.0 * (1.0 - (ttfr - 350.0) / 650.0), 0.0, 5.0);
    }
    double memScore = 5.0;
    if (rssMb.isPresent()) {
      double rss = rssMb.getAsDouble();
      memScore = rss <= 180.0 ? 5.0 : clamp(5.0 * (1.0 - (rss - 180.0) / 332.0), 0.0, 5.0);
    }
    return startupScore + memScore;
  }

  private static List<String> collectViolations(
      JfrAuditReport jfr,
      Optional<GatlingSummary> gatling,
      RegressionThresholds thresholds,
      double totalScore) {
    List<String> violations = new ArrayList<>();
    if (jfr.virtualThreads().pinnedOver20MsCount() > thresholds.maxPinnedOver20Ms()) {
      violations.add(
          "Pinned virtual threads >= 20ms ("
              + jfr.virtualThreads().pinnedOver20MsCount()
              + ") exceeded max "
              + thresholds.maxPinnedOver20Ms());
    }
    if (jfr.gc().pauseMaxMs() > thresholds.maxGcPauseMs()) {
      violations.add(
          String.format(
              "Max GC pause %.2f ms exceeded threshold %.2f ms",
              jfr.gc().pauseMaxMs(), thresholds.maxGcPauseMs()));
    }
    gatling.ifPresent(g -> collectGatlingViolations(g, thresholds, violations));
    if (totalScore < thresholds.minScore()) {
      violations.add(
          String.format(
              "Performance score %.1f is below minimum %.1f", totalScore, thresholds.minScore()));
    }
    return violations;
  }

  private static void collectGatlingViolations(
      GatlingSummary gatling, RegressionThresholds thresholds, List<String> violations) {
    if (gatling.errorRatePct() > thresholds.maxErrorRatePct()) {
      violations.add(
          String.format(
              "Error rate %.2f%% exceeded max %.2f%%",
              gatling.errorRatePct(), thresholds.maxErrorRatePct()));
    }
    if (gatling.p99LatencyMs() > thresholds.maxP99Ms()) {
      violations.add(
          String.format(
              "p99 latency %.2f ms exceeded max %.2f ms",
              gatling.p99LatencyMs(), thresholds.maxP99Ms()));
    }
    if (gatling.meanRps() < thresholds.minMeanRps()) {
      violations.add(
          String.format(
              "Mean RPS %.2f is below min %.2f", gatling.meanRps(), thresholds.minMeanRps()));
    }
  }

  private static double clamp(double value, double min, double max) {
    return Math.max(min, Math.min(max, value));
  }

  private static double round1(double value) {
    return Math.round(value * 10.0) / 10.0;
  }
}
