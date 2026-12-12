package io.kestrel.perf.stress;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import io.kestrel.Kestrel;
import io.kestrel.idempotency.IdempotencyFilter;
import io.kestrel.idempotency.InMemoryIdempotencyStore;
import io.kestrel.jdbc.Database;
import io.kestrel.jdbc.DatabaseConfig;
import io.kestrel.locks.InMemoryLockManager;
import io.kestrel.locks.JdbcLockManager;
import io.kestrel.locks.LockLease;
import io.kestrel.locks.LockManager;
import io.kestrel.outbox.Outbox;
import io.kestrel.outbox.OutboxRelay;
import io.kestrel.perf.audit.JfrAuditReport;
import io.kestrel.websocket.WebSocketRooms;
import io.kestrel.websocket.WebSocketSession;

import org.junit.jupiter.api.Test;

/**
 * High-contention virtual-thread stress tests for Idempotency, LockManager, OutboxRelay, and
 * WebSocketRooms, verified with live JFR {@code jdk.VirtualThreadPinned} auditing.
 */
class FeatureConcurrencyStressTest {

  @Test
  void idempotencyFilterSingleExecutionAndReplayIntegrityZeroPinning() throws Exception {
    JfrAuditReport report =
        CoreConcurrencyStressTest.runWithJfrPinningAudit(
            () -> {
              InMemoryIdempotencyStore store = InMemoryIdempotencyStore.builder().build();
              IdempotencyFilter filter =
                  IdempotencyFilter.builder(store)
                      .ttl(Duration.ofMinutes(5))
                      .required(true)
                      .build();
              AtomicInteger executions = new AtomicInteger();
              Kestrel app =
                  Kestrel.create()
                      .filter(filter)
                      .routes(
                          r ->
                              r.post(
                                  "/pay",
                                  (req, res) -> {
                                    executions.incrementAndGet();
                                    try {
                                      Thread.sleep(30);
                                    } catch (InterruptedException ignored) {
                                      Thread.currentThread().interrupt();
                                    }
                                    res.status(201).send("paid");
                                  }))
                      .build();
              app.start(0);
              try (HttpClient client = HttpClient.newHttpClient()) {
                URI uri = URI.create("http://localhost:" + app.actualPort() + "/pay");
                AtomicInteger createdCount = new AtomicInteger();
                AtomicInteger conflictCount = new AtomicInteger();
                CoreConcurrencyStressTest.runVirtualBurst(
                    40,
                    idx -> {
                      HttpRequest request =
                          HttpRequest.newBuilder(uri)
                              .header("Idempotency-Key", "burst-key-1")
                              .POST(HttpRequest.BodyPublishers.ofString("{\"amount\":100}"))
                              .build();
                      var resp = client.send(request, HttpResponse.BodyHandlers.ofString());
                      if (resp.statusCode() == 201) {
                        createdCount.incrementAndGet();
                      } else if (resp.statusCode() == 409) {
                        conflictCount.incrementAndGet();
                      } else {
                        throw new AssertionError("Unexpected status: " + resp.statusCode());
                      }
                    });
                assertThat(executions.get()).isEqualTo(1);
                assertThat(createdCount.get()).isGreaterThanOrEqualTo(1);
                assertThat(createdCount.get() + conflictCount.get()).isEqualTo(40);

                CoreConcurrencyStressTest.runVirtualBurst(
                    20,
                    idx -> {
                      HttpRequest replay =
                          HttpRequest.newBuilder(uri)
                              .header("Idempotency-Key", "burst-key-1")
                              .POST(HttpRequest.BodyPublishers.ofString("{\"amount\":100}"))
                              .build();
                      var resp = client.send(replay, HttpResponse.BodyHandlers.ofString());
                      if (resp.statusCode() != 201) {
                        throw new AssertionError("Unexpected replay status: " + resp.statusCode());
                      }
                      if (!"true"
                          .equals(resp.headers().firstValue("Idempotency-Replayed").orElse(null))) {
                        throw new AssertionError("Missing Idempotency-Replayed header");
                      }
                    });
                assertThat(executions.get()).isEqualTo(1);
              } finally {
                app.stop();
              }
              return null;
            });
    assertThat(report.virtualThreads().pinnedOver20MsCount())
        .as("pinning hotspots: %s", report.virtualThreads().pinningHotspots())
        .isZero();
  }

  @Test
  void lockManagersEnforceMutualExclusionAndMonotonicFencingTokensZeroPinning() throws Exception {
    JfrAuditReport report =
        CoreConcurrencyStressTest.runWithJfrPinningAudit(
            () -> {
              verifyLockContention(InMemoryLockManager.create(), 80);
              DatabaseConfig dbCfg =
                  DatabaseConfig.builder("jdbc:h2:mem:stress_locks;DB_CLOSE_DELAY=-1")
                      .username("sa")
                      .password("")
                      .maximumPoolSize(8)
                      .build();
              try (Database db = Database.create(dbCfg)) {
                verifyLockContention(JdbcLockManager.builder(db).build(), 40);
              }
              return null;
            });
    assertThat(report.virtualThreads().pinnedOver20MsCount())
        .as("pinning hotspots: %s", report.virtualThreads().pinningHotspots())
        .isZero();
  }

  @Test
  void outboxRelayMultiWorkerClaimingDispatchesEveryEventExactlyOnceZeroPinning() throws Exception {
    JfrAuditReport report =
        CoreConcurrencyStressTest.runWithJfrPinningAudit(
            () -> {
              DatabaseConfig dbCfg =
                  DatabaseConfig.builder("jdbc:h2:mem:stress_outbox;DB_CLOSE_DELAY=-1")
                      .username("sa")
                      .password("")
                      .maximumPoolSize(8)
                      .build();
              try (Database db = Database.create(dbCfg)) {
                Outbox outbox = Outbox.builder(db).autoCreateTable(true).build();
                int totalEvents = 150;
                for (int i = 0; i < totalEvents; i++) {
                  String id = "evt-" + i;
                  db.inTransaction(
                      () -> outbox.append("order.created", "Order", id, "{\"id\":\"" + id + "\"}"));
                }

                Set<String> dispatched = ConcurrentHashMap.newKeySet();
                AtomicInteger calls = new AtomicInteger();
                List<OutboxRelay> relays =
                    List.of(
                        buildRelay(db, dispatched, calls),
                        buildRelay(db, dispatched, calls),
                        buildRelay(db, dispatched, calls));
                relays.forEach(OutboxRelay::start);
                try {
                  long deadline = System.currentTimeMillis() + 10_000L;
                  while (dispatched.size() < totalEvents && System.currentTimeMillis() < deadline) {
                    Thread.sleep(20);
                  }
                } finally {
                  relays.forEach(OutboxRelay::close);
                }
                assertThat(dispatched).hasSize(totalEvents);
                assertThat(calls.get()).isEqualTo(totalEvents);
                assertThat(relays.getFirst().stats().deadLetterCount()).isZero();
              }
              return null;
            });
    assertThat(report.virtualThreads().pinnedOver20MsCount())
        .as("pinning hotspots: %s", report.virtualThreads().pinningHotspots())
        .isZero();
  }

  @Test
  void webSocketRoomsConcurrentJoinBroadcastAndLeaveAllZeroPinning() throws Exception {
    JfrAuditReport report =
        CoreConcurrencyStressTest.runWithJfrPinningAudit(
            () -> {
              WebSocketRooms rooms = WebSocketRooms.create();
              AtomicInteger broadcastsReceived = new AtomicInteger();
              CoreConcurrencyStressTest.runVirtualBurst(
                  80,
                  idx -> {
                    WebSocketSession session = new StubSession("s-" + idx, broadcastsReceived);
                    rooms.join("room-a", session);
                    rooms.broadcastText("room-a", "hello-" + idx);
                    rooms.leaveAll(session);
                  });
              assertThat(rooms.roomSize("room-a")).isZero();
              assertThat(broadcastsReceived.get()).isGreaterThanOrEqualTo(80);
              return null;
            });
    assertThat(report.virtualThreads().pinnedOver20MsCount())
        .as("pinning hotspots: %s", report.virtualThreads().pinningHotspots())
        .isZero();
  }

  private static OutboxRelay buildRelay(Database db, Set<String> dispatched, AtomicInteger calls) {
    return OutboxRelay.builder(
            db,
            event -> {
              calls.incrementAndGet();
              dispatched.add(event.aggregateId());
            })
        .batchSize(10)
        .pollInterval(Duration.ofMillis(10))
        .build();
  }

  private static void verifyLockContention(LockManager manager, int threads) throws Exception {
    AtomicInteger holders = new AtomicInteger();
    AtomicInteger maxHolders = new AtomicInteger();
    AtomicLong lastToken = new AtomicLong();
    CoreConcurrencyStressTest.runVirtualBurst(
        threads,
        idx -> {
          LockLease lease =
              manager.acquire("hot-lock", Duration.ofSeconds(5), Duration.ofSeconds(10));
          try {
            int now = holders.incrementAndGet();
            maxHolders.accumulateAndGet(now, Math::max);
            long prev = lastToken.getAndSet(lease.fencingToken());
            if (lease.fencingToken() <= prev) {
              throw new AssertionError(
                  "Non-monotonic fencing token: " + lease.fencingToken() + " <= " + prev);
            }
            Thread.sleep(2);
          } finally {
            holders.decrementAndGet();
            manager.release(lease);
          }
        });
    assertThat(maxHolders.get()).isEqualTo(1);
  }

  private static final class StubSession implements WebSocketSession {
    private final String id;
    private final AtomicInteger counter;

    private StubSession(String id, AtomicInteger counter) {
      this.id = id;
      this.counter = counter;
    }

    @Override
    public String id() {
      return id;
    }

    @Override
    public String path() {
      return "/ws/stress";
    }

    @Override
    public Optional<String> pathParam(String name) {
      return Optional.empty();
    }

    @Override
    public Optional<String> queryParam(String name) {
      return Optional.empty();
    }

    @Override
    public Optional<String> header(String name) {
      return Optional.empty();
    }

    @Override
    public String traceId() {
      return "stress-trace";
    }

    @Override
    public boolean isOpen() {
      return true;
    }

    @Override
    public void sendText(String text) {
      counter.incrementAndGet();
    }

    @Override
    public void sendBinary(byte[] bytes) {}

    @Override
    public void close(int code, String reason) {}
  }
}
