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

import io.kestrel.jdbc.Database;
import io.kestrel.jdbc.DatabaseConfig;

import org.junit.jupiter.api.Test;

class JdbcIdempotencyStoreTest {

  private static final class MutableClock extends Clock {
    private final AtomicLong millis = new AtomicLong(100_000L);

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
  void persistsClaimsReplaysConflictsAndExpirationsInDatabase() {
    MutableClock clock = new MutableClock();
    DatabaseConfig config =
        DatabaseConfig.builder("jdbc:h2:mem:idempotency_test;DB_CLOSE_DELAY=-1")
            .username("sa")
            .password("")
            .build();
    try (Database db = Database.create(config)) {
      JdbcIdempotencyStore store =
          JdbcIdempotencyStore.builder(db)
              .tableName("custom_idempotency_keys")
              .clock(clock)
              .build();
      assertThat(store.tableName()).isEqualTo("custom_idempotency_keys");

      Duration ttl = Duration.ofMinutes(5);
      assertThat(store.claim("key-1", "hash-1", ttl)).isEqualTo(ClaimResult.acquired());
      assertThat(store.claim("key-1", "hash-1", ttl)).isEqualTo(ClaimResult.inProgress());
      assertThat(store.claim("key-1", "hash-2", ttl)).isEqualTo(ClaimResult.hashMismatch());

      byte[] payload = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
      store.complete(
          "key-1", 201, Map.of("Content-Type", "application/json", "X-Id", "123"), payload, ttl);

      ClaimResult replay = store.claim("key-1", "hash-1", ttl);
      assertThat(replay).isInstanceOf(ClaimResult.Replay.class);
      IdempotencyRecord rec = ((ClaimResult.Replay) replay).record();
      assertThat(rec.status()).isEqualTo(201);
      assertThat(rec.headers())
          .containsEntry("Content-Type", "application/json")
          .containsEntry("X-Id", "123");
      assertThat(rec.body()).isEqualTo(payload);

      // Abandon removes IN_PROGRESS but preserves COMPLETED
      store.abandon("key-1");
      assertThat(store.claim("key-1", "hash-1", ttl)).isInstanceOf(ClaimResult.Replay.class);

      assertThat(store.claim("key-2", "hash-2", ttl)).isEqualTo(ClaimResult.acquired());
      store.abandon("key-2");
      assertThat(store.claim("key-2", "hash-2", ttl)).isEqualTo(ClaimResult.acquired());

      // Expired record is replaced
      clock.advance(Duration.ofMinutes(5));
      assertThat(store.claim("key-1", "hash-new", ttl)).isEqualTo(ClaimResult.acquired());

      // Ownership-verified complete/abandon & bulk deleteExpired
      store.complete("key-1", "wrong-hash", 200, Map.of(), payload, ttl);
      assertThat(store.claim("key-1", "hash-new", ttl)).isEqualTo(ClaimResult.inProgress());
      store.abandon("key-1", "wrong-hash");
      assertThat(store.claim("key-1", "hash-new", ttl)).isEqualTo(ClaimResult.inProgress());
      store.complete("key-1", "hash-new", 202, Map.of(), payload, ttl);
      assertThat(store.claim("key-1", "hash-new", ttl)).isInstanceOf(ClaimResult.Replay.class);
      clock.advance(Duration.ofMinutes(5));
      assertThat(store.deleteExpired()).isGreaterThanOrEqualTo(1);

      // Default factory works
      JdbcIdempotencyStore defaultStore = JdbcIdempotencyStore.create(db);
      assertThat(defaultStore.tableName()).isEqualTo("kestrel_idempotency_keys");
    }
  }

  @Test
  @SuppressWarnings("NullAway")
  void rejectsInvalidTableNameAndTtl() {
    DatabaseConfig config =
        DatabaseConfig.builder("jdbc:h2:mem:idempotency_val;DB_CLOSE_DELAY=-1")
            .username("sa")
            .password("")
            .build();
    try (Database db = Database.create(config)) {
      assertThatThrownBy(() -> JdbcIdempotencyStore.builder(db).tableName("bad-name;DROP"))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> JdbcIdempotencyStore.builder(db).tableName("123_keys"))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> JdbcIdempotencyStore.builder(db).clock(null))
          .isInstanceOf(NullPointerException.class);
      JdbcIdempotencyStore store = JdbcIdempotencyStore.create(db);
      assertThatThrownBy(() -> store.claim(" ", "h", Duration.ofSeconds(1)))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> store.claim("k", "h", Duration.ZERO))
          .isInstanceOf(IllegalArgumentException.class);
    }
  }
}
