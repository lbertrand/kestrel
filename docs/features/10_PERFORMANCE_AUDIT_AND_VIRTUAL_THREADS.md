# Feature: Performance Audit & Virtual Thread Insights

## Vision
Maintain Kestrel's performance leadership by providing developers with automated tools to detect virtual thread bottlenecks and generate objective performance scores for their applications.

## Technical Rationale
Virtual threads are extremely powerful but fragile; a single `synchronized` block in a legacy library can destroy scalability. By integrating deep JFR (Java Flight Recorder) analysis into our test suite, we make performance visible and actionable.

## Specification

### 1. JFR Pinning Detection
Automated analysis of Gatling test runs to identify `jdk.VirtualThreadPinned` events.
*   **Thresholds**: Any pinning event longer than 20ms should trigger a build warning.
*   **Carrier Health**: Monitor `ForkJoinPool` health to ensure carrier threads aren't saturated.

### 2. Kestrel Performance Scoring
A standardized metric to compare different Kestrel deployments or configurations.
*   **Throughput**: Mean RPS at < 50ms latency.
*   **Latency**: P99 response time under 80% saturation.
*   **Switching**: Efficiency of virtual thread context switches.
*   **Memory**: RSS per 1000 active connections.

## Implementation Plan
1.  **JFR Tooling**: Implement a Java-based JFR parser that extracts pinning stack traces.
2.  **Report Integration**: Update the `report-analyzer.py` to include virtual thread health metrics.
3.  **Scoring CLI**: Create a tool that consumes Gatling results and JFR data to output a single "Kestrel Performance Score".
4.  **Pinning Guard**: Add a CI step that fails if performance regressions or new pinning events are detected.
