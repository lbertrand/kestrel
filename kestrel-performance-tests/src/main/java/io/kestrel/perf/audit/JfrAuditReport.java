package io.kestrel.perf.audit;

import java.util.List;

/**
 * Structured JFR virtual-thread, allocation, GC, and CPU diagnostics extracted from a recording.
 *
 * @param virtualThreads Virtual-thread lifecycle, pinning, and parking diagnostics.
 * @param allocations Object allocation and {@link ThreadLocal} sampling diagnostics.
 * @param gc Garbage-collection pause and live-heap diagnostics.
 * @param cpu JVM and machine CPU utilization diagnostics.
 */
public record JfrAuditReport(
    VirtualThreadMetrics virtualThreads,
    AllocationMetrics allocations,
    GcMetrics gc,
    CpuMetrics cpu) {

  /** Virtual-thread creation, pinning, and downstream parking metrics. */
  public record VirtualThreadMetrics(
      long createdCount,
      long pinnedCount,
      long pinnedOver20MsCount,
      double pinnedMaxMs,
      List<StackHotspot> pinningHotspots,
      long parkCount,
      double parkTotalMs,
      double parkMaxMs,
      List<StackHotspot> parkingHotspots) {}

  /** Object allocation sampling and {@link ThreadLocal} hygiene metrics. */
  public record AllocationMetrics(
      long sampleCount,
      long totalSampledBytes,
      long threadLocalSamples,
      List<AllocationHotspot> topAllocations) {}

  /** Garbage-collection pause and post-GC live heap metrics. */
  public record GcMetrics(
      long gcCount,
      double pauseTotalMs,
      double pauseMaxMs,
      double liveHeapAvgMb,
      double liveHeapMaxMb) {}

  /** CPU utilization percentages observed across the recording. */
  public record CpuMetrics(
      double jvmAvgPct, double jvmMaxPct, double systemAvgPct, double systemMaxPct) {}

  /** Aggregated stack/class hotspot for virtual-thread pinning or parking events. */
  public record StackHotspot(
      String location, long count, double totalDurationMs, double maxDurationMs) {}

  /** Aggregated allocation hotspot by allocated Java class name. */
  public record AllocationHotspot(String className, long sampleCount, long totalBytes) {}
}
