package io.kestrel.perf.audit;

/**
 * Guardrail thresholds evaluated by {@link PerformanceScorer}.
 *
 * @param maxErrorRatePct Maximum allowed HTTP error percentage.
 * @param maxP99Ms Maximum allowed p99 latency in milliseconds.
 * @param minMeanRps Minimum required mean throughput in requests per second.
 * @param maxPinnedOver20Ms Maximum allowed virtual-thread pinning events >= 20ms.
 * @param maxGcPauseMs Maximum allowed single GC pause duration in milliseconds.
 * @param minScore Minimum required composite Kestrel Performance Score (0–100).
 */
public record RegressionThresholds(
    double maxErrorRatePct,
    double maxP99Ms,
    double minMeanRps,
    long maxPinnedOver20Ms,
    double maxGcPauseMs,
    double minScore) {

  /**
   * Returns default CI regression thresholds for Kestrel benchmarks.
   *
   * @return Default {@link RegressionThresholds}.
   */
  public static RegressionThresholds defaults() {
    return new RegressionThresholds(0.0, 50.0, 0.0, 0L, 100.0, 70.0);
  }
}
