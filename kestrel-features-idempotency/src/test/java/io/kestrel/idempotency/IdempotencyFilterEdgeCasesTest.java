package io.kestrel.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import io.kestrel.KestrelRequest;
import io.kestrel.exception.PayloadTooLargeException;
import io.kestrel.http.CapturingResponse;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class IdempotencyFilterEdgeCasesTest {

  @Test
  void executeSupportsPassthrough429AbandonEmptyReplayAndSuppressedAbandonFailure() {
    InMemoryIdempotencyStore store = InMemoryIdempotencyStore.builder().build();
    assertThat(IdempotencyFilter.builder(store).ttl(Duration.ofMillis(1)).build()).isNotNull();
    IdempotencyFilter filter =
        IdempotencyFilter.builder(store)
            .ttl(Duration.ofSeconds(10))
            .maxBodyBytes(4)
            .maxResponseBodyBytes(8)
            .build();

    AtomicBoolean passthroughRan = new AtomicBoolean();
    filter.execute(
        stubReq("POST", "/a", null, "hi"),
        CapturingResponse.buffering(),
        (req, res) -> {
          passthroughRan.set(true);
          res.status(204).send();
        });
    assertThat(passthroughRan.get()).isTrue();

    // 429 and 500 responses must abandon the key and not replay
    CapturingResponse res429 = CapturingResponse.buffering();
    filter.execute(
        stubReq("POST", "/a", "k429", "hi"), res429, (req, res) -> res.status(429).send());
    assertThat(res429.statusCode()).isEqualTo(429);
    assertThat(store.claim("k429", "other", Duration.ofSeconds(1)))
        .isInstanceOf(ClaimResult.Acquired.class);

    // Empty body replay calls response.send()
    CapturingResponse first204 = CapturingResponse.buffering();
    filter.execute(
        stubReq("POST", "/a", "k204", "hi"), first204, (req, res) -> res.status(204).send());
    CapturingResponse replay204 = CapturingResponse.buffering();
    filter.execute(
        stubReq("POST", "/a", "k204", "hi"), replay204, (req, res) -> res.status(500).send());
    assertThat(replay204.statusCode()).isEqualTo(204);
    assertThat(replay204.capturedHeaders())
        .containsEntry(IdempotencyFilter.HEADER_REPLAYED, "true");

    // Exact maxBodyBytes (4) succeeds while maxBodyBytes+1 (5) throws
    filter.execute(
        stubReq("POST", "/a", "kexact", "1234"),
        CapturingResponse.buffering(),
        (q, s) -> s.status(204).send());
    assertThatThrownBy(
            () ->
                filter.execute(
                    stubReq("POST", "/a", "kover", "12345"),
                    CapturingResponse.buffering(),
                    (q, s) -> {}))
        .isInstanceOf(PayloadTooLargeException.class);
  }

  @Test
  void abandonFailureAddsSuppressedAndRecordAndStoreDefaultsWork() {
    IdempotencyStore throwingAbandon =
        new IdempotencyStore() {
          @Override
          public ClaimResult claim(String key, String requestHash, Duration ttl) {
            return new ClaimResult.Acquired();
          }

          @Override
          public void complete(
              String key, int status, Map<String, String> headers, byte[] body, Duration ttl) {}

          @Override
          public void abandon(String key) {
            throw new IllegalStateException("abandon boom");
          }
        };
    assertThatThrownBy(() -> throwingAbandon.abandon("k", "h"))
        .isInstanceOf(IllegalStateException.class);
    IdempotencyFilter filter = IdempotencyFilter.builder(throwingAbandon).build();
    assertThatThrownBy(
            () ->
                filter.execute(
                    stubReq("POST", "/a", "k1", "a"),
                    CapturingResponse.buffering(),
                    (q, s) -> {
                      throw new IllegalArgumentException("handler boom");
                    }))
        .isInstanceOf(IllegalArgumentException.class)
        .hasSuppressedException(new IllegalStateException("abandon boom"));

    IdempotencyRecord r1 =
        new IdempotencyRecord(
            "k",
            "h",
            IdempotencyRecord.State.COMPLETED,
            200,
            Map.of("X-A", "1"),
            new byte[] {1},
            Instant.now());
    assertThat(r1.hashCode()).isNotZero();
    assertThat(r1)
        .isNotEqualTo(
            new IdempotencyRecord(
                "k",
                "h",
                IdempotencyRecord.State.COMPLETED,
                201,
                Map.of("X-A", "1"),
                new byte[] {1},
                r1.expiresAt()));
  }

  @Test
  void keyBoundsMethodUriAndScopeDifferentiateFingerprints() {
    InMemoryIdempotencyStore store = InMemoryIdempotencyStore.builder().build();
    IdempotencyFilter filter = IdempotencyFilter.builder(store).build();

    // Key boundary: 255 chars + '!' (0x21) + '~' (0x7E) valid; 256 or 0x7F invalid
    String maxKey = "!~" + "a".repeat(253);
    filter.execute(
        stubReq("POST", "/u1", maxKey, "b"),
        CapturingResponse.buffering(),
        (q, s) -> s.status(200).send("1"));
    CapturingResponse diffMethod = CapturingResponse.buffering();
    filter.execute(
        stubReq("PUT", "/u1", maxKey, "b"), diffMethod, (q, s) -> s.status(200).send("2"));
    assertThat(diffMethod.statusCode()).isEqualTo(422);

    CapturingResponse diffScope = CapturingResponse.buffering();
    filter.execute(
        stubReq("POST", "/u1", maxKey, "b"),
        diffScope,
        "tenantB",
        (q, s) -> s.status(200).send("3"));
    assertThat(diffScope.statusCode()).isEqualTo(200);

    CapturingResponse badLen = CapturingResponse.buffering();
    filter.execute(stubReq("POST", "/u1", "a".repeat(256), "b"), badLen, (q, s) -> {});
    assertThat(badLen.statusCode()).isEqualTo(400);

    CapturingResponse badChar = CapturingResponse.buffering();
    filter.execute(stubReq("POST", "/u1", "bad\u007Fkey", "b"), badChar, (q, s) -> {});
    assertThat(badChar.statusCode()).isEqualTo(400);

    assertThatThrownBy(() -> IdempotencyFilter.builder(store).ttl(Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> IdempotencyFilter.builder(store).maxBodyBytes(0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> IdempotencyFilter.builder(store).maxResponseBodyBytes(0))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static KestrelRequest stubReq(String method, String uri, String key, String body) {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    return (KestrelRequest)
        java.lang.reflect.Proxy.newProxyInstance(
            KestrelRequest.class.getClassLoader(),
            new Class<?>[] {KestrelRequest.class},
            (p, m, a) ->
                switch (m.getName()) {
                  case "method" -> method;
                  case "uri", "path" -> uri;
                  case "header" ->
                      a != null
                              && a.length == 1
                              && IdempotencyFilter.DEFAULT_HEADER.equalsIgnoreCase((String) a[0])
                          ? Optional.ofNullable(key)
                          : Optional.empty();
                  case "inputStream" -> new ByteArrayInputStream(bytes);
                  case "body" -> body;
                  case "headers" -> java.util.List.of();
                  case "pathParam", "queryParam", "cookie" -> Optional.empty();
                  case "queryParams" -> java.util.List.of();
                  case "cookies" -> Map.of();
                  default -> null;
                });
  }
}
