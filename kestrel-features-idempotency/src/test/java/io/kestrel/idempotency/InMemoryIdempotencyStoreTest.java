package io.kestrel.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

class InMemoryIdempotencyStoreTest {

  private static final class MutableClock extends Clock {
    private final AtomicLong millis = new AtomicLong(10_000L);

    void advance(Duration duration) {
      millis.addAndGet(duration.toMillis());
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
  void claimCompleteReplayHashMismatchInProgressAndAbandon() {
    MutableClock clock = new MutableClock();
    InMemoryIdempotencyStore store = InMemoryIdempotencyStore.builder().clock(clock).build();
    Duration ttl = Duration.ofMinutes(10);

    assertThat(store.claim("k1", "h1", ttl)).isEqualTo(ClaimResult.acquired());
    assertThat(store.size()).isEqualTo(1);
    assertThat(store.claim("k1", "h1", ttl)).isEqualTo(ClaimResult.inProgress());
    assertThat(store.claim("k1", "h2", ttl)).isEqualTo(ClaimResult.hashMismatch());

    byte[] body = "{\"id\":1}".getBytes(StandardCharsets.UTF_8);
    store.complete("k1", 201, Map.of("X-Order", "42"), body, ttl);

    ClaimResult replay = store.claim("k1", "h1", ttl);
    assertThat(replay).isInstanceOf(ClaimResult.Replay.class);
    IdempotencyRecord record = ((ClaimResult.Replay) replay).record();
    assertThat(record.status()).isEqualTo(201);
    assertThat(record.headers()).containsEntry("X-Order", "42");
    assertThat(record.body()).isEqualTo(body);
    assertThat(record.toString()).contains("k1").contains("COMPLETED");

    // Abandon must not remove COMPLETED entries
    store.abandon("k1");
    assertThat(store.claim("k1", "h1", ttl)).isInstanceOf(ClaimResult.Replay.class);

    // Abandon removes IN_PROGRESS entries
    assertThat(store.claim("k2", "h2", ttl)).isEqualTo(ClaimResult.acquired());
    store.abandon("k2");
    assertThat(store.claim("k2", "h2", ttl)).isEqualTo(ClaimResult.acquired());

    // TTL expiration allows re-claim
    clock.advance(Duration.ofMinutes(10));
    assertThat(store.claim("k1", "h2", ttl)).isEqualTo(ClaimResult.acquired());
  }

  @Test
  void boundedStoreEvictsExpiredAndEarliestExpiringKeys() {
    MutableClock clock = new MutableClock();
    InMemoryIdempotencyStore store =
        InMemoryIdempotencyStore.builder().maxEntries(2).clock(clock).build();

    assertThat(store.claim("a", "ha", Duration.ofSeconds(10))).isEqualTo(ClaimResult.acquired());
    store.complete("a", "ha", 200, Map.of(), new byte[0], Duration.ofSeconds(10));
    assertThat(store.claim("b", "hb", Duration.ofSeconds(20))).isEqualTo(ClaimResult.acquired());
    store.complete("b", "hb", 200, Map.of(), new byte[0], Duration.ofSeconds(20));
    assertThat(store.size()).isEqualTo(2);

    // Not expired yet -> earliest expiring completed ("a") evicted before inserting "c"
    assertThat(store.claim("c", "hc", Duration.ofSeconds(30))).isEqualTo(ClaimResult.acquired());
    assertThat(store.size()).isEqualTo(2);
    assertThat(store.claim("a", "ha", Duration.ofSeconds(10))).isEqualTo(ClaimResult.acquired());
    // In-progress ("a") must not be evicted when capacity is reached
    assertThat(store.claim("b2", "hb2", Duration.ofSeconds(30))).isEqualTo(ClaimResult.acquired());
    assertThat(store.claim("a", "ha", Duration.ofSeconds(10))).isEqualTo(ClaimResult.inProgress());

    // Advance past all TTLs -> expired entries pruned
    clock.advance(Duration.ofSeconds(40));
    assertThat(store.claim("d", "hd", Duration.ofSeconds(10))).isEqualTo(ClaimResult.acquired());
    assertThat(store.size()).isEqualTo(1);
  }

  @Test
  @SuppressWarnings("NullAway")
  void validatesRecordAndStoreArguments() {
    InMemoryIdempotencyStore store = InMemoryIdempotencyStore.builder().maxEntries(1).build();
    assertThatThrownBy(() -> InMemoryIdempotencyStore.builder().maxEntries(0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> InMemoryIdempotencyStore.builder().clock(null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> store.claim(" ", "h", Duration.ofSeconds(1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> store.claim("k", "h", Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);

    Instant exp = Instant.ofEpochMilli(5000);
    IdempotencyRecord r1 =
        new IdempotencyRecord(
            "k",
            "h",
            IdempotencyRecord.State.COMPLETED,
            200,
            Map.of("a", "b"),
            new byte[] {1},
            exp);
    IdempotencyRecord r2 =
        new IdempotencyRecord(
            "k",
            "h",
            IdempotencyRecord.State.COMPLETED,
            200,
            Map.of("a", "b"),
            new byte[] {1},
            exp);
    assertThat(r1).isEqualTo(r2).hasSameHashCodeAs(r2);
    byte[] copy = r1.body();
    copy[0] = 99;
    assertThat(r1.body()).containsExactly((byte) 1);

    assertThatThrownBy(
            () ->
                new IdempotencyRecord(
                    " ", "h", IdempotencyRecord.State.COMPLETED, 200, Map.of(), new byte[0], exp))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new IdempotencyRecord(
                    "k", " ", IdempotencyRecord.State.COMPLETED, 200, Map.of(), new byte[0], exp))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new IdempotencyRecord(
                    "k", "h", IdempotencyRecord.State.COMPLETED, -1, Map.of(), new byte[0], exp))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
