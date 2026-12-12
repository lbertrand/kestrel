package io.kestrel.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import io.kestrel.jdbc.Database;
import io.kestrel.jdbc.DatabaseConfig;
import io.kestrel.observability.HealthStatus;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class OutboxLeaseExpiryAndRecoveryTest {

  private static final class MutableClock extends Clock {
    private final AtomicLong millis = new AtomicLong(1_000_000L);

    void advance(Duration d) {
      millis.addAndGet(d.toMillis());
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return Instant.ofEpochMilli(millis.get());
    }
  }

  @Test
  void stopsDispatchingAfterMidBatchLeaseExpiryAndReleasesRemainingOnStop() {
    MutableClock clock = new MutableClock();
    DatabaseConfig config =
        DatabaseConfig.builder("jdbc:h2:mem:p47_outbox_lease;DB_CLOSE_DELAY=-1")
            .username("sa")
            .password("")
            .build();
    try (Database db = Database.create(config)) {
      Outbox outbox = Outbox.builder(db).clock(clock).build();
      outbox.append("e.1", "Order", "1", "p1");
      outbox.append("e.2", "Order", "2", "p2");

      List<String> dispatched = new ArrayList<>();
      OutboxRelay relay =
          OutboxRelay.builder(
                  db,
                  event -> {
                    dispatched.add(event.aggregateId());
                    // Advance clock past claimLease during first event
                    clock.advance(Duration.ofSeconds(10));
                  })
              .claimLease(Duration.ofSeconds(5))
              .skipLocked(false)
              .clock(clock)
              .build();

      int count = relay.pollOnce();
      assertThat(count).isEqualTo(1);
      assertThat(dispatched).containsExactly("1");
      assertThat(relay.stats().publishedCount()).isEqualTo(1);
      assertThat(relay.stats().pendingCount()).isEqualTo(1);
      relay.close();

      // Now test stop() mid-batch releases remaining claimed row immediately
      outbox.append("e.3", "Order", "3", "p3");
      AtomicReference<OutboxRelay> relayRef = new AtomicReference<>();
      List<String> secondBatch = new ArrayList<>();
      OutboxRelay stopRelay =
          OutboxRelay.builder(
                  db,
                  event -> {
                    secondBatch.add(event.aggregateId());
                    relayRef.get().close();
                  })
              .claimLease(Duration.ofMinutes(5))
              .clock(clock)
              .build();
      relayRef.set(stopRelay);
      assertThat(stopRelay.pollOnce()).isEqualTo(1);
      assertThat(secondBatch).containsExactly("2");

      // Remaining event "3" should have next_attempt_at_millis <= clock.millis() (released on stop)
      long nextAttempt =
          db.queryOne(
                  "SELECT next_attempt_at_millis FROM kestrel_outbox WHERE aggregate_id = ?",
                  r -> r.getLong("next_attempt_at_millis"),
                  "3")
              .orElseThrow();
      assertThat(nextAttempt).isLessThanOrEqualTo(clock.millis());
    }
  }

  @Test
  void markPublishedFailureOrLostLeaseDoesNotDeadLetterEventAndHealthCheckSanitizesErrors() {
    MutableClock clock = new MutableClock();
    DatabaseConfig config =
        DatabaseConfig.builder("jdbc:h2:mem:p47_outbox_health;DB_CLOSE_DELAY=-1")
            .username("sa")
            .password("")
            .build();
    try (Database db = Database.create(config)) {
      Outbox outbox = Outbox.builder(db).clock(clock).build();
      outbox.append("e.1", "Order", "1", "p1");

      // Simulate lost lease right during dispatch so markPublished updates 0 rows
      OutboxRelay relay =
          OutboxRelay.builder(
                  db,
                  event ->
                      db.update(
                          "UPDATE kestrel_outbox SET next_attempt_at_millis = ? WHERE id = ?",
                          clock.millis() + 99_999L,
                          event.id()))
              .maxAttempts(1)
              .claimLease(Duration.ofSeconds(10))
              .clock(clock)
              .build();

      relay.pollOnce();
      // Should NOT have moved to DEAD_LETTER even with maxAttempts=1 because dispatch succeeded
      assertThat(relay.stats().deadLetterCount()).isEqualTo(0L);
      relay.close();

      OutboxRelay brokenRelay =
          OutboxRelay.builder(db, e -> {})
              .tableName("missing_outbox_table")
              .autoCreateTable(false)
              .build();
      var health = OutboxHealthCheck.of(brokenRelay).check();
      assertThat(health.status()).isEqualTo(HealthStatus.DOWN);
      assertThat(health.details()).containsEntry("error", "outbox database unavailable");
      brokenRelay.close();
    }
  }
}
