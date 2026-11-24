# Feature: Performance Audit & Virtual Thread Insights

## Vision
Maintain Kestrel's performance leadership on **Java 25 LTS** by automating visibility into virtual thread scalability, memory allocation pressure, downstream resource contention, and Project Leyden startup/warmup metrics.

## Technical Rationale
With **JEP 491** in Java 24/25 eliminating virtual-thread pinning on `synchronized` monitors, carrier pinning is no longer the primary bottleneck for pure Java libraries. Instead, high-concurrency virtual-thread services degrade due to **excessive per-request heap allocation / GC pauses**, **downstream connection pool queuing and saturation**, **`ThreadLocal` retention across millions of virtual threads**, and **slow JIT warmup**. Integrating automated JFR analysis into Gatling benchmark runs surfaces these real-world Java 25 bottlenecks early.

## Specification

### 1. JFR Virtual Thread & Concurrency Diagnostics
Automated JFR parsing after Gatling runs covering:
*   **Pinning Guardrail**: Retain monitoring for `jdk.VirtualThreadPinned` events (> 20ms warning) to catch rare JNI/FFM native frames or class-initialization locks.
*   **Allocation & GC Pressure**: Track allocation rate (`jdk.ObjectAllocationSample` / TLAB allocations) and GC pause time under sustained virtual-thread saturation—directly validating zero-lookup `MediaCodec<T>` paths.
*   **Pool Queuing & Backpressure**: Detect virtual-thread parking hotspots (`jdk.ThreadPark`) caused by downstream resource pools (e.g., JDBC connections) under burst traffic.
*   **`ThreadLocal` Leak Hygiene**: Flag heavy `ThreadLocal` usage in favor of **Java 25 finalized `ScopedValue`**.

### 2. Kestrel Performance Scoring & Leyden Metrics
A standardized metric to compare deployments (baseline HotSpot vs. Java 25 Leyden AOT Cache + Compact Object Headers):
*   **Startup & Warmup**: Time-to-first-request and time-to-peak RPS (leveraging JEP 514/515 AOT caches).
*   **Throughput**: Mean RPS at < 50ms latency.
*   **Latency**: P99 response time under 80% saturation.
*   **Memory**: RSS and heap allocation per 1,000 active connections (evaluating JEP 519 Compact Object Headers).

## Implementation Plan
1.  **JFR Tooling**: Implemented zero-dependency Java 25 JFR parser (`JfrAuditAnalyzer`, `JfrAuditReport`) in `kestrel-performance-tests` extracting virtual-thread pinning (`>= 20ms`), virtual-thread parking hotspots, allocation sampling hotspots (`jdk.ObjectAllocationSample`), `ThreadLocal` sample counts, GC pauses, live heap, and CPU load.
2.  **Report Integration**: Updated `scripts/report-analyzer.py` to incorporate allocation hotspots, virtual-thread parking hotspots, >20ms pinning counts, and the Kestrel Performance Score (`audit-summary.json`).
3.  **Scoring CLI**: Created `PerformanceAuditCli`, `GatlingLogParser`, `PerformanceScorer`, and `RegressionThresholds` scoring runs from `0` to `100` (Reliability `25`, Latency `25`, Throughput `20`, Virtual-Thread & GC Hygiene `20`, Startup/Footprint `10`).
4.  **Performance Regression Guard**: Added `scripts/verify-performance-guard.sh` and `--guard` / `--profile jdbc` (`JdbcSimulation`) to `scripts/run-performance-tests.sh`.

## Usage

### Run Live Benchmark + JFR Audit & Guardrail Check
```bash
./scripts/verify-performance-guard.sh --mode aot --profile jdbc
```

### Run Audit CLI Against Existing Artifacts
```bash
./scripts/verify-performance-guard.sh \
  --jfr performance-reports/<run>/kestrel-jfr-recording.jfr \
  --gatling-log performance-reports/<run>/gatling_console_output.log \
  --min-score 70 --max-p99-ms 50 --max-pinned-20ms 0
```

## Observed Audit Results (`verify-performance-guard.sh --mode aot --profile jdbc`)
- **Kestrel Performance Score**: `84.5 / 100.0` (Reliability `25.0/25`, Latency `25.0/25`, Throughput `4.5/20`, Hygiene `20.0/20`, Footprint `10.0/10`) — **Guardrails: PASS**
- **Gatling (`JdbcSimulation`)**: `6,755` requests, `0` KO (`0.00%` error rate), `225.17` mean RPS, `1.0 ms` mean / `2.0 ms` p95 / `5.0 ms` p99
- **Virtual Threads**: `16` created (HTTP/1.1 keep-alive), `0` pinned (`0` >= 20ms), `0` parked >= 1ms
- **GC & Heap**: `5` GCs, `22.06 ms` total pause (`7.17 ms` max), `12.87 MB` avg live heap (`18.05 MB` max)
- **Allocations & Hygiene**: `1,650` samples (`774.51 MB` sampled), `0` `ThreadLocal` samples; top sampled types: `[B` (`522.23 MB`), `io.kestrel.example.aot.Note` (`78.51 MB`), `[Ljava.lang.Object;` (`69.04 MB`), `[Lorg.h2.value.Value;` (`25.91 MB`)
