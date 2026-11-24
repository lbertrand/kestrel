package io.kestrel.perf.audit;

import java.util.List;

/**
 * Composite 0–100 Kestrel Performance Score and guardrail evaluation result.
 *
 * @param totalScore Weighted total score (0–100).
 * @param reliabilityScore Error-rate score (0–25).
 * @param latencyScore Tail p99 latency score (0–25).
 * @param throughputScore Mean RPS score (0–20).
 * @param hygieneScore Virtual-thread pinning, ThreadLocal, and GC pause hygiene score (0–20).
 * @param footprintScore Startup TTFR and RSS / live-heap footprint score (0–10).
 * @param violations List of regression guardrail violation messages.
 */
public record PerformanceScore(
    double totalScore,
    double reliabilityScore,
    double latencyScore,
    double throughputScore,
    double hygieneScore,
    double footprintScore,
    List<String> violations) {

  /**
   * Returns whether all regression guardrails passed.
   *
   * @return {@code true} if {@link #violations()} is empty.
   */
  public boolean passed() {
    return violations.isEmpty();
  }
}
