package io.kestrel.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import io.kestrel.jdbc.Database;
import io.kestrel.jdbc.DatabaseConfig;
import io.kestrel.media.MediaWriter;
import io.kestrel.observability.HealthResult;
import io.kestrel.observability.HealthStatus;

import org.junit.jupiter.api.Test;

class OutboxIntegrationTest {

  private static Database newH2(String name) {
    return Database.create(
        DatabaseConfig.builder("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1")
            .username("sa")
            .password("")
            .build());
  }

  private static MediaWriter<String> jsonStringWriter() {
    return new MediaWriter<>() {
      @Override
      public String contentType() {
        return "application/json";
      }

      @Override
      public void write(String value, OutputStream out) {
        try {
          out.write(value.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
          throw new IllegalStateException(e);
        }
      }
    };
  }

  @Test
  void joinsAmbientTransactionAtomicallyAndPublishesBatch() {
    MutableClock clock = new MutableClock(1_000_000L);
    try (Database db = newH2("outbox_atomic")) {
      db.execute("CREATE TABLE orders (id VARCHAR(64) PRIMARY KEY, total INT NOT NULL)");
      Outbox outbox = Outbox.builder(db).clock(clock).build();
      assertThat(outbox.tableName()).isEqualTo("kestrel_outbox");

      // Rolled-back transaction must NOT persist the outbox event
      assertThatThrownBy(
              () ->
                  db.inTransactionVoid(
                      () -> {
                        db.update("INSERT INTO orders (id, total) VALUES (?, ?)", "ord-0", 100);
                        outbox.append("order.created", "Order", "ord-0", "{\"id\":\"ord-0\"}");
                        throw new IllegalStateException("simulated failure");
                      }))
          .isInstanceOf(IllegalStateException.class);

      // Committed transaction persists both domain row and outbox event
      long eventId =
          db.inTransaction(
              () -> {
                db.update("INSERT INTO orders (id, total) VALUES (?, ?)", "ord-1", 250);
                return outbox.appendJson(
                    "order.created", "Order", "ord-1", "{\"id\":\"ord-1\"}", jsonStringWriter());
              });
      assertThat(eventId).isPositive();

      List<OutboxEvent> delivered = new CopyOnWriteArrayList<>();
      try (OutboxRelay relay =
          OutboxRelay.builder(db, delivered::add).clock(clock).batchSize(10).build()) {
        assertThat(relay.stats()).isEqualTo(new OutboxStats(1, 0, 0));
        assertThat(relay.stats().totalCount()).isEqualTo(1);

        int count = relay.pollOnce();
        assertThat(count).isEqualTo(1);
        assertThat(delivered).hasSize(1);
        OutboxEvent event = delivered.getFirst();
        assertThat(event.id()).isEqualTo(eventId);
        assertThat(event.eventType()).isEqualTo("order.created");
        assertThat(event.aggregateType()).isEqualTo("Order");
        assertThat(event.aggregateId()).isEqualTo("ord-1");
        assertThat(event.payload()).isEqualTo("{\"id\":\"ord-1\"}");
        assertThat(event.status()).isEqualTo(OutboxEvent.Status.PENDING);
        assertThat(event.attempts()).isZero();
        assertThat(event.lastError()).isNull();

        assertThat(relay.stats()).isEqualTo(new OutboxStats(0, 1, 0));
        assertThat(relay.pollOnce()).isZero();

        clock.advanceMillis(60_000L);
        assertThat(relay.purgePublishedOlderThan(Duration.ofSeconds(30))).isEqualTo(1);
        assertThat(relay.stats()).isEqualTo(new OutboxStats(0, 0, 0));
        assertThatThrownBy(() -> relay.purgePublishedOlderThan(Duration.ZERO))
            .isInstanceOf(IllegalArgumentException.class);
      }
      // OutboxHealthCheck reports DOWN on missing table / DatabaseException instead of throwing
      try (OutboxRelay brokenRelay =
          OutboxRelay.builder(db, event -> {})
              .tableName("missing_outbox_table")
              .autoCreateTable(false)
              .build()) {
        assertThat(OutboxHealthCheck.of(brokenRelay, 0).check().status())
            .isEqualTo(io.kestrel.observability.HealthStatus.DOWN);
      }
    }
  }

  @Test
  void retriesWithExponentialBackoffAndMovesToDeadLetter() {
    MutableClock clock = new MutableClock(10_000L);
    try (Database db = newH2("outbox_retry")) {
      Outbox outbox =
          Outbox.builder(db).tableName("custom_outbox").clock(clock).autoCreateTable(true).build();
      outbox.append("email.send", "User", "u-1", "{}");

      AtomicInteger attempts = new AtomicInteger();
      String longMsg = "x".repeat(2500);
      OutboxDispatcher flaky =
          event -> {
            int n = attempts.incrementAndGet();
            if (n == 1) {
              throw new IllegalStateException("");
            }
            if (n == 2) {
              throw new IllegalStateException(longMsg);
            }
            throw new IllegalStateException("permanent failure");
          };

      try (OutboxRelay relay =
          OutboxRelay.builder(db, flaky)
              .tableName("custom_outbox")
              .autoCreateTable(false)
              .skipLocked(false)
              .initialBackoff(Duration.ofMillis(100))
              .maxBackoff(Duration.ofMillis(150))
              .maxAttempts(3)
              .claimLease(Duration.ofMillis(50))
              .clock(clock)
              .build()) {
        // Attempt 1 -> fails, next attempt at 10_000 + 100 = 10_100
        assertThat(relay.pollOnce()).isEqualTo(1);
        assertThat(relay.stats()).isEqualTo(new OutboxStats(1, 0, 0));

        // Before backoff elapses, nothing is claimed
        clock.advanceMillis(50);
        assertThat(relay.pollOnce()).isZero();

        // Attempt 2 -> fails with long message, backoff capped at 150ms
        clock.advanceMillis(100);
        assertThat(relay.pollOnce()).isEqualTo(1);
        assertThat(relay.stats()).isEqualTo(new OutboxStats(1, 0, 0));

        // Attempt 3 -> reaches maxAttempts=3 -> DEAD_LETTER
        clock.advanceMillis(200);
        assertThat(relay.pollOnce()).isEqualTo(1);
        assertThat(relay.stats()).isEqualTo(new OutboxStats(0, 0, 1));

        OutboxHealthCheck lenient = OutboxHealthCheck.of(relay);
        assertThat(lenient.check().status()).isEqualTo(HealthStatus.UP);

        OutboxHealthCheck strict = OutboxHealthCheck.of(relay, 0);
        HealthResult strictResult = strict.check();
        assertThat(strictResult.status()).isEqualTo(HealthStatus.DOWN);
        assertThat(strictResult.details()).containsEntry("deadLetterCount", 1L);
      }
    }
  }

  @Test
  void scheduledBackgroundRelayPollsAndReportsHealth() throws Exception {
    try (Database db = newH2("outbox_sched")) {
      Outbox outbox = Outbox.create(db);
      CountDownLatch latch = new CountDownLatch(1);
      List<String> types = new CopyOnWriteArrayList<>();

      OutboxRelay relay =
          OutboxRelay.builder(
                  db,
                  event -> {
                    types.add(event.eventType());
                    latch.countDown();
                  })
              .pollInterval(Duration.ofMillis(20))
              .build();

      OutboxHealthCheck health = OutboxHealthCheck.of(relay);
      assertThat(relay.isRunning()).isFalse();
      assertThat(health.check().status()).isEqualTo(HealthStatus.UP);

      relay.start();
      assertThat(relay.isRunning()).isTrue();
      outbox.append("invoice.paid", "Invoice", "inv-9", "{\"amount\":99}");

      assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
      assertThat(types).containsExactly("invoice.paid");

      relay.stop(Duration.ofSeconds(2));
      assertThat(relay.isClosed()).isTrue();
      assertThat(relay.isRunning()).isFalse();
      assertThat(relay.pollOnce()).isZero();
      assertThat(health.check().status()).isEqualTo(HealthStatus.DOWN);
      assertThatThrownBy(relay::start).isInstanceOf(IllegalStateException.class);
    }
  }

  @Test
  void validatesInputsAndEdgeCases() {
    Instant now = Instant.now();
    assertThatThrownBy(
            () ->
                new OutboxEvent(
                    -1, "t", "a", "1", "{}", OutboxEvent.Status.PENDING, 0, now, null, now))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new OutboxEvent(
                    1, " ", "a", "1", "{}", OutboxEvent.Status.PENDING, 0, now, null, now))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new OutboxEvent(
                    1, "t", " ", "1", "{}", OutboxEvent.Status.PENDING, 0, now, null, now))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new OutboxEvent(
                    1, "t", "a", " ", "{}", OutboxEvent.Status.PENDING, 0, now, null, now))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new OutboxEvent(
                    1, "t", "a", "1", "{}", OutboxEvent.Status.PENDING, -1, now, null, now))
        .isInstanceOf(IllegalArgumentException.class);

    assertThatThrownBy(() -> new OutboxStats(-1, 0, 0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new OutboxStats(0, -1, 0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new OutboxStats(0, 0, -1))
        .isInstanceOf(IllegalArgumentException.class);

    try (Database db = newH2("outbox_val")) {
      assertThatThrownBy(() -> Outbox.builder(db).tableName("bad-name!"))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> Outbox.builder(db).tableName(" "))
          .isInstanceOf(IllegalArgumentException.class);

      Outbox outbox = Outbox.create(db);
      assertThatThrownBy(() -> outbox.append(" ", "Order", "1", "{}"))
          .isInstanceOf(IllegalArgumentException.class);

      assertThatThrownBy(() -> OutboxRelay.builder(db, e -> {}).pollInterval(Duration.ZERO))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> OutboxRelay.builder(db, e -> {}).batchSize(0))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> OutboxRelay.builder(db, e -> {}).maxAttempts(0))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(
              () ->
                  OutboxRelay.builder(db, e -> {})
                      .initialBackoff(Duration.ofSeconds(10))
                      .maxBackoff(Duration.ofSeconds(1))
                      .build())
          .isInstanceOf(IllegalArgumentException.class);

      try (OutboxRelay relay = OutboxRelay.builder(db, e -> {}).build()) {
        assertThatThrownBy(() -> OutboxHealthCheck.of(relay, -1))
            .isInstanceOf(IllegalArgumentException.class);
      }
    }
  }

  private static final class MutableClock extends Clock {
    private final AtomicLong millis;

    MutableClock(long initialMillis) {
      this.millis = new AtomicLong(initialMillis);
    }

    void advanceMillis(long delta) {
      millis.addAndGet(delta);
    }

    @Override
    public ZoneOffset getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(java.time.ZoneId zone) {
      return this;
    }

    @Override
    public long millis() {
      return millis.get();
    }

    @Override
    public Instant instant() {
      return Instant.ofEpochMilli(millis.get());
    }
  }
}
