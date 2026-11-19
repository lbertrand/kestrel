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
1.  **JFR Tooling**: Implement a Java-based JFR parser extracting allocation hotspots, parking contention, GC metrics, and rare pinning stack traces.
2.  **Report Integration**: Update `scripts/report-analyzer.py` to incorporate JFR virtual-thread health, GC, and warmup metrics.
3.  **Scoring CLI**: Create a CLI tool consuming Gatling results and JFR recordings to output a single "Kestrel Performance Score."
4.  **Performance Regression Guard**: Add a CI benchmark step verifying zero throughput/allocation regressions and zero unexpected pinning events.
