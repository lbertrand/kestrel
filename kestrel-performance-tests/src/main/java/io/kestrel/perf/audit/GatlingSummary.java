package io.kestrel.perf.audit;

/**
 * Aggregated Gatling simulation throughput, latency, and error metrics.
 *
 * @param totalRequests Total requests executed.
 * @param okRequests Successful requests.
 * @param koRequests Failed requests.
 * @param meanRps Mean throughput in requests per second.
 * @param meanLatencyMs Mean response time in milliseconds.
 * @param p95LatencyMs 95th percentile response time in milliseconds.
 * @param p99LatencyMs 99th percentile response time in milliseconds.
 * @param maxLatencyMs Maximum response time in milliseconds.
 */
public record GatlingSummary(
    long totalRequests,
    long okRequests,
    long koRequests,
    double meanRps,
    double meanLatencyMs,
    double p95LatencyMs,
    double p99LatencyMs,
    double maxLatencyMs) {

  /**
   * Computes the percentage of failed ({@code KO}) requests.
   *
   * @return Error rate in percent ({@code 0.0} when {@link #totalRequests()} is zero).
   */
  public double errorRatePct() {
    if (totalRequests <= 0) {
      return 0.0;
    }
    return (koRequests * 100.0) / totalRequests;
  }
}
