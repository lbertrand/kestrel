package io.kestrel.perf.audit;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import io.kestrel.perf.audit.JfrAuditReport.AllocationHotspot;
import io.kestrel.perf.audit.JfrAuditReport.AllocationMetrics;
import io.kestrel.perf.audit.JfrAuditReport.CpuMetrics;
import io.kestrel.perf.audit.JfrAuditReport.GcMetrics;
import io.kestrel.perf.audit.JfrAuditReport.StackHotspot;
import io.kestrel.perf.audit.JfrAuditReport.VirtualThreadMetrics;

import jdk.jfr.consumer.RecordedClass;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedFrame;
import jdk.jfr.consumer.RecordedStackTrace;
import jdk.jfr.consumer.RecordingFile;

/** Zero-dependency Java 25 JFR parser extracting virtual-thread, allocation, and GC metrics. */
public final class JfrAuditAnalyzer {

  private static final int MAX_HOTSPOTS = 10;
  private static final double PINNING_WARNING_THRESHOLD_MS = 20.0;
  private static final double BYTES_PER_MB = 1024.0 * 1024.0;

  private JfrAuditAnalyzer() {}

  /**
   * Parses a {@code .jfr} recording into a {@link JfrAuditReport}.
   *
   * @param jfrFile Path to the JFR recording file.
   * @return Extracted {@link JfrAuditReport}.
   * @throws IOException if the JFR file cannot be read.
   */
  public static JfrAuditReport analyze(Path jfrFile) throws IOException {
    Objects.requireNonNull(jfrFile, "jfrFile must not be null");
    Accumulator acc = new Accumulator();
    try (RecordingFile file = new RecordingFile(jfrFile)) {
      while (file.hasMoreEvents()) {
        acc.accept(file.readEvent());
      }
    }
    return acc.build();
  }

  static final class Accumulator {

    private long vtCreated;
    private long vtPinned;
    private long vtPinnedOver20Ms;
    private double vtPinnedMaxMs;
    private final Map<String, HotspotCounter> pinningHotspots = new HashMap<>();

    private long vtParkCount;
    private double vtParkTotalMs;
    private double vtParkMaxMs;
    private final Map<String, HotspotCounter> parkingHotspots = new HashMap<>();

    private long allocSampleCount;
    private long allocTotalBytes;
    private long threadLocalSamples;
    private final Map<String, AllocCounter> allocHotspots = new HashMap<>();

    private long gcCount;
    private double gcPauseTotalMs;
    private double gcPauseMaxMs;
    private double liveHeapSumMb;
    private long liveHeapSamples;
    private double liveHeapMaxMb;

    private double jvmCpuSum;
    private double jvmCpuMax;
    private double sysCpuSum;
    private double sysCpuMax;
    private long cpuSamples;

    void accept(RecordedEvent event) {
      String name = event.getEventType().getName();
      switch (name) {
        case "jdk.VirtualThreadStart" -> vtCreated++;
        case "jdk.VirtualThreadPinned" -> recordPinning(event);
        case "jdk.ThreadPark" -> recordParking(event);
        case "jdk.ObjectAllocationSample" -> recordAllocation(event, "weight");
        case "jdk.ObjectAllocationInNewTLAB" -> recordAllocation(event, "tlabSize");
        case "jdk.GarbageCollection" -> gcCount++;
        case "jdk.GCPhasePause" -> recordGcPause(event);
        case "jdk.GCHeapSummary" -> recordHeapSummary(event);
        case "jdk.CPULoad" -> recordCpuLoad(event);
        default -> {
          // Ignore other JFR events.
        }
      }
    }

    private void recordPinning(RecordedEvent event) {
      recordPinning(durationMs(event), resolveFrameLocation(event.getStackTrace()));
    }

    void recordPinning(double durationMs, String location) {
      vtPinned++;
      if (durationMs >= PINNING_WARNING_THRESHOLD_MS) {
        vtPinnedOver20Ms++;
      }
      if (durationMs > vtPinnedMaxMs) {
        vtPinnedMaxMs = durationMs;
      }
      pinningHotspots.computeIfAbsent(location, k -> new HotspotCounter()).add(durationMs);
    }

    private void recordParking(RecordedEvent event) {
      if (event.getThread() == null) {
        return;
      }
      double durationMs = durationMs(event);
      vtParkCount++;
      vtParkTotalMs += durationMs;
      if (durationMs > vtParkMaxMs) {
        vtParkMaxMs = durationMs;
      }
      String location = resolveParkLocation(event);
      parkingHotspots.computeIfAbsent(location, k -> new HotspotCounter()).add(durationMs);
    }

    private void recordAllocation(RecordedEvent event, String sizeField) {
      long bytes = event.hasField(sizeField) ? event.getLong(sizeField) : 0L;
      String className = "unknown";
      if (event.hasField("objectClass")) {
        RecordedClass rc = event.getClass("objectClass");
        if (rc != null) {
          className = rc.getName();
        }
      }
      allocSampleCount++;
      allocTotalBytes += bytes;
      allocHotspots.computeIfAbsent(className, k -> new AllocCounter()).add(bytes);
      if (className.contains("ThreadLocal")
          || stackContains(event.getStackTrace(), "ThreadLocal")) {
        threadLocalSamples++;
      }
    }

    private void recordGcPause(RecordedEvent event) {
      double durationMs = durationMs(event);
      gcPauseTotalMs += durationMs;
      if (durationMs > gcPauseMaxMs) {
        gcPauseMaxMs = durationMs;
      }
    }

    private void recordHeapSummary(RecordedEvent event) {
      if (event.hasField("when") && "After GC".equals(event.getString("when"))) {
        double usedMb = event.getLong("heapUsed") / BYTES_PER_MB;
        liveHeapSumMb += usedMb;
        liveHeapSamples++;
        if (usedMb > liveHeapMaxMb) {
          liveHeapMaxMb = usedMb;
        }
      }
    }

    private void recordCpuLoad(RecordedEvent event) {
      double jvmPct = (event.getDouble("jvmUser") + event.getDouble("jvmSystem")) * 100.0;
      double sysPct = event.getDouble("machineTotal") * 100.0;
      jvmCpuSum += jvmPct;
      sysCpuSum += sysPct;
      cpuSamples++;
      if (jvmPct > jvmCpuMax) {
        jvmCpuMax = jvmPct;
      }
      if (sysPct > sysCpuMax) {
        sysCpuMax = sysPct;
      }
    }

    JfrAuditReport build() {
      VirtualThreadMetrics vt =
          new VirtualThreadMetrics(
              vtCreated,
              vtPinned,
              vtPinnedOver20Ms,
              vtPinnedMaxMs,
              topHotspots(pinningHotspots),
              vtParkCount,
              vtParkTotalMs,
              vtParkMaxMs,
              topHotspots(parkingHotspots));
      List<AllocationHotspot> topAllocs =
          allocHotspots.entrySet().stream()
              .map(
                  e ->
                      new AllocationHotspot(
                          e.getKey(), e.getValue().count, e.getValue().totalBytes))
              .sorted(Comparator.comparingLong(AllocationHotspot::totalBytes).reversed())
              .limit(MAX_HOTSPOTS)
              .toList();
      AllocationMetrics allocs =
          new AllocationMetrics(allocSampleCount, allocTotalBytes, threadLocalSamples, topAllocs);
      double avgHeap = liveHeapSamples > 0 ? liveHeapSumMb / liveHeapSamples : 0.0;
      GcMetrics gc = new GcMetrics(gcCount, gcPauseTotalMs, gcPauseMaxMs, avgHeap, liveHeapMaxMb);
      double avgJvm = cpuSamples > 0 ? jvmCpuSum / cpuSamples : 0.0;
      double avgSys = cpuSamples > 0 ? sysCpuSum / cpuSamples : 0.0;
      CpuMetrics cpu = new CpuMetrics(avgJvm, jvmCpuMax, avgSys, sysCpuMax);
      return new JfrAuditReport(vt, allocs, gc, cpu);
    }

    private static List<StackHotspot> topHotspots(Map<String, HotspotCounter> map) {
      return map.entrySet().stream()
          .map(
              e ->
                  new StackHotspot(
                      e.getKey(), e.getValue().count, e.getValue().totalMs, e.getValue().maxMs))
          .sorted(Comparator.comparingDouble(StackHotspot::totalDurationMs).reversed())
          .limit(MAX_HOTSPOTS)
          .toList();
    }
  }

  private static double durationMs(RecordedEvent event) {
    return event.getDuration().toNanos() / 1_000_000.0;
  }

  private static String resolveParkLocation(RecordedEvent event) {
    if (event.hasField("parkedClass")) {
      RecordedClass parkedClass = event.getClass("parkedClass");
      if (parkedClass != null) {
        return parkedClass.getName();
      }
    }
    return resolveFrameLocation(event.getStackTrace());
  }

  private static String resolveFrameLocation(RecordedStackTrace stack) {
    if (stack == null || stack.getFrames().isEmpty()) {
      return "unknown";
    }
    for (RecordedFrame frame : stack.getFrames()) {
      String typeName = frameTypeName(frame);
      if (!typeName.isEmpty()
          && !typeName.startsWith("jdk.internal.")
          && !typeName.startsWith("java.lang.VirtualThread")) {
        return typeName + "#" + frame.getMethod().getName();
      }
    }
    RecordedFrame first = stack.getFrames().getFirst();
    String firstType = frameTypeName(first);
    return firstType.isEmpty() ? "unknown" : firstType + "#" + first.getMethod().getName();
  }

  private static boolean stackContains(RecordedStackTrace stack, String needle) {
    if (stack == null) {
      return false;
    }
    for (RecordedFrame frame : stack.getFrames()) {
      if (frameTypeName(frame).contains(needle)) {
        return true;
      }
    }
    return false;
  }

  private static String frameTypeName(RecordedFrame frame) {
    var method = frame.getMethod();
    return method != null && method.getType() != null ? method.getType().getName() : "";
  }

  private static final class HotspotCounter {
    private long count;
    private double totalMs;
    private double maxMs;

    void add(double durationMs) {
      count++;
      totalMs += durationMs;
      if (durationMs > maxMs) {
        maxMs = durationMs;
      }
    }
  }

  private static final class AllocCounter {
    private long count;
    private long totalBytes;

    void add(long bytes) {
      count++;
      totalBytes += bytes;
    }
  }
}
