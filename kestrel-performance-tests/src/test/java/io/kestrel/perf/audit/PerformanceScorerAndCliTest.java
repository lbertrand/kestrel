package io.kestrel.perf.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;

import io.kestrel.perf.audit.JfrAuditReport.AllocationHotspot;
import io.kestrel.perf.audit.JfrAuditReport.AllocationMetrics;
import io.kestrel.perf.audit.JfrAuditReport.CpuMetrics;
import io.kestrel.perf.audit.JfrAuditReport.GcMetrics;
import io.kestrel.perf.audit.JfrAuditReport.StackHotspot;
import io.kestrel.perf.audit.JfrAuditReport.VirtualThreadMetrics;

import jdk.jfr.Recording;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PerformanceScorerAndCliTest {

  @Test
  void parsesGatlingConsoleOutputWithCommasAndHyphens() {
    String log =
        """
        ================================================================================
        ---- Global Information --------------------------------------------------------
        > request count                                     135,015 (OK=135,015 KO=-     )
        > min response time (ms)                                  0 |      0 |      -
        > max response time (ms)                                115 |    115 |      -
        > mean response time (ms)                                 1 |      1 |      -
        > response time 95th percentile (ms)                      3 |      3 |      -
        > response time 99th percentile (ms)                      9 |      9 |      -
        > mean throughput (rps)                            1,500.17 |   1500 |      -
        ---- Response Time Distribution ------------------------------------------------
        """;
    // Test standard pipe-separated Gatling summary format
    String pipeLog =
        """
        > request count                                       |   135,015 |   135,015 |         -
        > max response time (ms)                              |       115 |       115 |         -
        > mean response time (ms)                             |         1 |         1 |         -
        > response time 95th percentile (ms)                  |         3 |         3 |         -
        > response time 99th percentile (ms)                  |         9 |         9 |         -
        > mean throughput (rps)                               |  1,500.17 |  1,500.17 |         -
        """;

    GatlingSummary summary = GatlingLogParser.parseContent(pipeLog);
    assertThat(summary.totalRequests()).isEqualTo(135_015L);
    assertThat(summary.okRequests()).isEqualTo(135_015L);
    assertThat(summary.koRequests()).isZero();
    assertThat(summary.errorRatePct()).isZero();
    assertThat(summary.meanRps()).isEqualTo(1500.17);
    assertThat(summary.meanLatencyMs()).isEqualTo(1.0);
    assertThat(summary.p95LatencyMs()).isEqualTo(3.0);
    assertThat(summary.p99LatencyMs()).isEqualTo(9.0);
    assertThat(summary.maxLatencyMs()).isEqualTo(115.0);
    assertThat(GatlingLogParser.parseContent(log).totalRequests()).isZero();
    assertThat(GatlingLogParser.parseContent("mean throughput (rps) | -").meanRps()).isZero();
  }

  @Test
  void scoresHealthyAndDegradedRunsWithGuardrailViolations() {
    JfrAuditReport healthyJfr =
        new JfrAuditReport(
            new VirtualThreadMetrics(500, 0, 0, 0.0, List.of(), 10, 5.0, 1.0, List.of()),
            new AllocationMetrics(
                200, 4 * 1024 * 1024L, 0, List.of(new AllocationHotspot("byte[]", 50, 1024))),
            new GcMetrics(10, 20.0, 5.0, 12.0, 24.0),
            new CpuMetrics(10.0, 25.0, 30.0, 50.0));
    GatlingSummary healthyGatling =
        new GatlingSummary(100_000, 100_000, 0, 1200.0, 2.0, 3.0, 5.0, 20.0);

    PerformanceScore passScore =
        PerformanceScorer.score(
            healthyJfr,
            Optional.of(healthyGatling),
            OptionalDouble.of(275.0),
            OptionalDouble.of(150.0),
            RegressionThresholds.defaults());
    assertThat(passScore.passed()).isTrue();
    assertThat(passScore.totalScore()).isEqualTo(100.0);

    JfrAuditReport degradedJfr =
        new JfrAuditReport(
            new VirtualThreadMetrics(
                500,
                2,
                2,
                35.0,
                List.of(new StackHotspot("Native#call", 2, 70.0, 35.0)),
                5,
                20.0,
                10.0,
                List.of()),
            new AllocationMetrics(1000, 100 * 1024 * 1024L, 150, List.of()),
            new GcMetrics(50, 500.0, 120.0, 128.0, 192.0),
            new CpuMetrics(80.0, 95.0, 90.0, 99.0));
    GatlingSummary degradedGatling =
        new GatlingSummary(1000, 900, 100, 200.0, 60.0, 120.0, 180.0, 500.0);

    PerformanceScore failScore =
        PerformanceScorer.score(
            degradedJfr,
            Optional.of(degradedGatling),
            OptionalDouble.of(800.0),
            OptionalDouble.of(400.0),
            new RegressionThresholds(0.0, 50.0, 500.0, 0L, 100.0, 70.0));
    assertThat(failScore.passed()).isFalse();
    assertThat(failScore.totalScore()).isLessThan(70.0);
    assertThat(failScore.violations())
        .anyMatch(v -> v.contains("Pinned virtual threads"))
        .anyMatch(v -> v.contains("Max GC pause"))
        .anyMatch(v -> v.contains("Error rate"))
        .anyMatch(v -> v.contains("p99 latency"))
        .anyMatch(v -> v.contains("Mean RPS"))
        .anyMatch(v -> v.contains("Performance score"));

    // JFR-only scoring (no Gatling, no TTFR/RSS) with high heap > 64 MB
    PerformanceScore jfrOnlyHighHeap =
        PerformanceScorer.score(
            degradedJfr,
            Optional.empty(),
            OptionalDouble.empty(),
            OptionalDouble.empty(),
            RegressionThresholds.defaults());
    assertThat(jfrOnlyHighHeap.reliabilityScore()).isEqualTo(25.0);
    assertThat(jfrOnlyHighHeap.footprintScore()).isLessThan(10.0);

    // JFR-only with low heap <= 64 MB, and partial TTFR / RSS combinations
    PerformanceScore jfrOnlyLowHeap =
        PerformanceScorer.score(
            healthyJfr,
            Optional.empty(),
            OptionalDouble.empty(),
            OptionalDouble.empty(),
            RegressionThresholds.defaults());
    assertThat(jfrOnlyLowHeap.footprintScore()).isEqualTo(10.0);
    assertThat(
            PerformanceScorer.score(
                    healthyJfr,
                    Optional.of(healthyGatling),
                    OptionalDouble.of(300.0),
                    OptionalDouble.empty(),
                    RegressionThresholds.defaults())
                .footprintScore())
        .isEqualTo(10.0);
    assertThat(
            PerformanceScorer.score(
                    healthyJfr,
                    Optional.of(healthyGatling),
                    OptionalDouble.empty(),
                    OptionalDouble.of(150.0),
                    RegressionThresholds.defaults())
                .footprintScore())
        .isEqualTo(10.0);
    assertThat(new GatlingSummary(0, 0, 0, 0, 0, 0, 0, 0).errorRatePct()).isZero();
  }

  @Test
  void executesCliReportJsonOutAndRegressionExitCodes(@TempDir Path tempDir) throws Exception {
    Path jfrFile = tempDir.resolve("cli.jfr");
    try (Recording recording = new Recording()) {
      recording.enable("jdk.VirtualThreadStart");
      recording.enable("jdk.ThreadPark").withThreshold(Duration.ZERO);
      recording.enable("jdk.ObjectAllocationSample").with("throttle", "1000/s");
      recording.start();
      Thread.ofVirtual()
          .start(
              () -> {
                byte[] buf = new byte[65536];
                assertThat(buf).hasSize(65536);
              })
          .join();
      Thread.ofPlatform()
          .start(() -> java.util.concurrent.locks.LockSupport.parkNanos(2_000_000L))
          .join();
      recording.stop();
      recording.dump(jfrFile);
    }

    Path logFile = tempDir.resolve("gatling.log");
    Files.writeString(
        logFile,
        """
        > request count                                       |   10,000 |   10,000 |         -
        > max response time (ms)                              |       15 |       15 |         -
        > mean response time (ms)                             |        1 |        1 |         -
        > response time 95th percentile (ms)                  |        2 |        2 |         -
        > response time 99th percentile (ms)                  |        4 |        4 |         -
        > mean throughput (rps)                               | 1,100.00 | 1,100.00 |         -
        """);
    Path jsonOut = tempDir.resolve("out/audit.json");

    var outBuf = new ByteArrayOutputStream();
    var errBuf = new ByteArrayOutputStream();
    int passExit =
        PerformanceAuditCli.run(
            new String[] {
              "--jfr",
              jfrFile.toString(),
              "--gatling-log",
              logFile.toString(),
              "--json-out",
              jsonOut.toString(),
              "--ttfr-ms",
              "280",
              "--rss-mb",
              "155",
              "--fail-on-regression"
            },
            new PrintStream(outBuf, true, StandardCharsets.UTF_8),
            new PrintStream(errBuf, true, StandardCharsets.UTF_8));

    assertThat(passExit).isZero();
    assertThat(outBuf.toString(StandardCharsets.UTF_8))
        .contains("Kestrel Performance Audit")
        .contains("Guardrails: PASS");
    assertThat(Files.readString(jsonOut)).contains("\"passed\": true");

    int failExit =
        PerformanceAuditCli.run(
            new String[] {
              "--jfr", jfrFile.toString(),
              "--gatling-log", logFile.toString(),
              "--min-rps", "5000",
              "--max-p99-ms", "2",
              "--max-error-rate", "0",
              "--max-pinned-20ms", "0",
              "--max-gc-pause-ms", "10",
              "--min-score", "99",
              "--fail-on-regression"
            },
            new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8),
            new PrintStream(errBuf, true, StandardCharsets.UTF_8));
    assertThat(failExit).isEqualTo(2);

    assertThat(
            PerformanceAuditCli.run(
                new String[] {"--unknown"},
                new PrintStream(new ByteArrayOutputStream()),
                new PrintStream(new ByteArrayOutputStream())))
        .isEqualTo(1);
    assertThat(
            PerformanceAuditCli.run(
                new String[] {"--jfr", tempDir.resolve("missing.jfr").toString()},
                new PrintStream(new ByteArrayOutputStream()),
                new PrintStream(new ByteArrayOutputStream())))
        .isEqualTo(1);
    assertThat(
            PerformanceAuditCli.run(
                new String[] {"--jfr"},
                new PrintStream(new ByteArrayOutputStream()),
                new PrintStream(new ByteArrayOutputStream())))
        .isEqualTo(1);
    assertThat(
            PerformanceAuditCli.run(
                new String[] {"--fail-on-regression"},
                new PrintStream(new ByteArrayOutputStream()),
                new PrintStream(new ByteArrayOutputStream())))
        .isEqualTo(1);
    assertThat(
            PerformanceAuditCli.run(
                new String[] {"--jfr", jfrFile.toString()},
                new PrintStream(new ByteArrayOutputStream()),
                new PrintStream(new ByteArrayOutputStream())))
        .isZero();
  }
}
