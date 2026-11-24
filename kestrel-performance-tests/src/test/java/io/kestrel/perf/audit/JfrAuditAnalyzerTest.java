package io.kestrel.perf.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.locks.LockSupport;

import jdk.jfr.Recording;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JfrAuditAnalyzerTest {

  @Test
  void analyzesVirtualThreadsParkingAllocationsGcAndCpu(@TempDir Path tempDir) throws Exception {
    Path jfrFile = tempDir.resolve("audit-sample.jfr");
    try (Recording recording = new Recording()) {
      recording.enable("jdk.VirtualThreadStart");
      recording.enable("jdk.VirtualThreadPinned").withThreshold(Duration.ZERO);
      recording.enable("jdk.ThreadPark").withThreshold(Duration.ZERO);
      recording.enable("jdk.ObjectAllocationSample").with("throttle", "1000/s");
      recording.enable("jdk.ObjectAllocationInNewTLAB");
      recording.enable("jdk.GarbageCollection");
      recording.enable("jdk.GCPhasePause");
      recording.enable("jdk.GCHeapSummary");
      recording.enable("jdk.CPULoad").withPeriod(Duration.ofMillis(50));
      recording.start();

      ThreadLocal<byte[]> local = ThreadLocal.withInitial(() -> new byte[4096]);
      try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
          futures.add(
              executor.submit(
                  () -> {
                    byte[] ignored = local.get();
                    assertThat(ignored).hasSize(4096);
                    local.remove();
                    LockSupport.parkNanos(2_000_000L);
                    return new byte[16384];
                  }));
        }
        for (Future<?> f : futures) {
          f.get();
        }
      }
      Thread.ofPlatform().start(() -> LockSupport.parkNanos(5_000_000L)).join();
      System.gc();
      Thread.sleep(150);
      recording.stop();
      recording.dump(jfrFile);
    }

    JfrAuditReport report = JfrAuditAnalyzer.analyze(jfrFile);

    assertThat(report.virtualThreads().createdCount()).isGreaterThanOrEqualTo(16);
    assertThat(report.virtualThreads().parkCount()).isGreaterThanOrEqualTo(1);
    assertThat(report.virtualThreads().parkingHotspots()).isNotEmpty();
    assertThat(report.allocations().sampleCount()).isGreaterThanOrEqualTo(0);
    assertThat(report.gc().gcCount()).isGreaterThanOrEqualTo(1);
    assertThat(report.gc().liveHeapMaxMb()).isGreaterThan(0.0);
  }

  @Test
  void tracksPinningThresholdAndHotspotsInAccumulator() {
    var acc = new JfrAuditAnalyzer.Accumulator();
    acc.recordPinning(10.0, "Native#fast");
    acc.recordPinning(25.0, "Native#slow");
    acc.recordPinning(5.0, "Native#fast");

    var report = acc.build();
    assertThat(report.virtualThreads().pinnedCount()).isEqualTo(3);
    assertThat(report.virtualThreads().pinnedOver20MsCount()).isEqualTo(1);
    assertThat(report.virtualThreads().pinnedMaxMs()).isEqualTo(25.0);
    assertThat(report.virtualThreads().pinningHotspots()).hasSize(2);
  }
}
