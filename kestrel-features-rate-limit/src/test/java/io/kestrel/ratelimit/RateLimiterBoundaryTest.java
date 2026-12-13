package io.kestrel.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import io.kestrel.KestrelRequest;
import io.kestrel.security.Principal;
import io.kestrel.security.SecurityContext;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class RateLimiterBoundaryTest {

  @Test
  void builderAndPrincipalKeyAndUnknownIpFallbacksEnforceExactBounds() {
    assertThatThrownBy(() -> RateLimiter.builder().trustedProxyHops(-1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(
            RateLimiter.builder()
                .permits(1)
                .period(Duration.ofSeconds(1))
                .trustedProxyHops(0)
                .build())
        .isNotNull();
    assertThatThrownBy(() -> RateLimiter.builder().permits(0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> RateLimiter.builder().burst(0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> RateLimiter.builder().maxTrackedKeys(0))
        .isInstanceOf(IllegalArgumentException.class);

    AtomicLong millis = new AtomicLong(1_000L);
    Clock clock =
        new Clock() {
          @Override
          public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
          }

          @Override
          public Clock withZone(java.time.ZoneId zone) {
            return this;
          }

          @Override
          public Instant instant() {
            return Instant.ofEpochMilli(millis.get());
          }
        };

    RateLimiter principalLimiter =
        RateLimiter.builder()
            .permits(1)
            .burst(1)
            .period(Duration.ofSeconds(10))
            .key(RateLimitKey.PRINCIPAL)
            .clock(clock)
            .build();
    KestrelRequest req = stubReq(Optional.empty(), List.of());

    assertThat(principalLimiter.tryAcquire(req).allowed()).isTrue();
    assertThat(principalLimiter.tryAcquire(req).allowed()).isFalse();

    Principal p = Principal.builder("alice").build();
    SecurityContext.runAs(p, () -> assertThat(principalLimiter.tryAcquire(req).allowed()).isTrue());

    RateLimiter ipLimiter =
        RateLimiter.builder()
            .permits(1)
            .burst(1)
            .period(Duration.ofSeconds(10))
            .key(RateLimitKey.IP)
            .trustedProxyHops(1)
            .maxTrackedKeys(2)
            .clock(clock)
            .build();
    assertThat(ipLimiter.tryAcquire(stubReq(Optional.empty(), List.of(" , "))).allowed()).isTrue();
    assertThat(ipLimiter.tryAcquire(stubReq(Optional.empty(), List.of("203.0.113.9, "))).allowed())
        .isTrue();
    assertThat(ipLimiter.trackedKeyCount()).isEqualTo(2);

    millis.addAndGet(200_000L);
    assertThat(ipLimiter.tryAcquire(stubReq(Optional.of("10.0.0.5"), List.of())).allowed())
        .isTrue();
    assertThat(ipLimiter.trackedKeyCount()).isEqualTo(1);

    RateLimiter rawIpLimiter =
        RateLimiter.builder()
            .permits(1)
            .burst(1)
            .period(Duration.ofSeconds(10))
            .clock(clock)
            .build();
    assertThat(rawIpLimiter.tryAcquire(stubReq(Optional.of("1.1.1.1"), List.of())).allowed())
        .isTrue();
    assertThat(rawIpLimiter.tryAcquire(stubReq(Optional.of("2.2.2.2"), List.of())).allowed())
        .isTrue();
    millis.addAndGet(5_000L);
    assertThat(rawIpLimiter.tryAcquire(stubReq(Optional.of("1.1.1.1"), List.of())).allowed())
        .isFalse();
    millis.addAndGet(5_000L);
    assertThat(rawIpLimiter.tryAcquire(stubReq(Optional.of("1.1.1.1"), List.of())).allowed())
        .isTrue();

    RateLimiter headerLimiter =
        RateLimiter.builder()
            .permits(1)
            .period(Duration.ofSeconds(1))
            .keyHeader("X-Api-Key")
            .maxTrackedKeys(4)
            .clock(clock)
            .build();
    assertThat(headerLimiter.tryAcquire(stubReqWithHeader("k1")).allowed()).isTrue();
    assertThat(headerLimiter.tryAcquire(stubReqWithHeader("k1")).allowed()).isFalse();
    assertThat(headerLimiter.tryAcquire(stubReqWithHeader("k2")).allowed()).isTrue();
    assertThat(headerLimiter.tryAcquire(stubReq(Optional.empty(), List.of())).allowed()).isTrue();

    RateLimiter customLimiter =
        RateLimiter.builder()
            .permits(1)
            .period(Duration.ofSeconds(1))
            .keyExtractor(r -> r.header("X-Custom").orElse(null))
            .maxTrackedKeys(4)
            .clock(clock)
            .build();
    assertThat(customLimiter.tryAcquire(stubReqWithHeader("   ")).allowed()).isTrue();
    assertThat(customLimiter.tryAcquire(stubReqWithHeader(null)).allowed()).isFalse();
    String exact128 = "x".repeat(128);
    String over129 = "x".repeat(129);
    String other129 = "y".repeat(129);
    assertThat(customLimiter.tryAcquire(stubReqWithHeader(exact128)).allowed()).isTrue();
    assertThat(customLimiter.tryAcquire(stubReqWithHeader(over129)).allowed()).isTrue();
    assertThat(customLimiter.tryAcquire(stubReqWithHeader(other129)).allowed()).isTrue();

    RateLimiter secPrincipalLimiter =
        RateLimiter.builder()
            .permits(1)
            .period(Duration.ofSeconds(1))
            .key(RateLimitKey.PRINCIPAL)
            .build();
    io.kestrel.security.SecurityContext.runAs(
        io.kestrel.security.Principal.builder("alice").build(),
        () -> {
          assertThat(secPrincipalLimiter.tryAcquire(req).allowed()).isTrue();
          assertThat(secPrincipalLimiter.tryAcquire(req).allowed()).isFalse();
        });
    io.kestrel.security.SecurityContext.runAs(
        io.kestrel.security.Principal.builder("bob").build(),
        () -> assertThat(secPrincipalLimiter.tryAcquire(req).allowed()).isTrue());

    RateLimiter refillLimiter =
        RateLimiter.builder()
            .permits(10)
            .burst(10)
            .period(Duration.ofSeconds(1))
            .clock(clock)
            .build();
    for (int i = 0; i < 10; i++) {
      assertThat(refillLimiter.tryAcquire(req).allowed()).isTrue();
    }
    millis.addAndGet(50L);
    assertThat(refillLimiter.tryAcquire(req).allowed()).isFalse();
    millis.addAndGet(50L);
    var refilled = refillLimiter.tryAcquire(req);
    assertThat(refilled.allowed()).isTrue();
    assertThat(refilled.remaining()).isZero();

    var mapper = RateLimiter.exceptionMapper();
    var res = io.kestrel.http.CapturingResponse.buffering();
    assertThat(mapper.handle(new RuntimeException("other"), req, res)).isFalse();
    var decision = RateLimitDecision.rejected(5, Duration.ofSeconds(2));
    assertThat(mapper.handle(new RateLimitExceededException("too many", decision), req, res))
        .isTrue();
    assertThat(res.capturedHeaders()).containsKey(RateLimiter.HEADER_LIMIT);
  }

  @Test
  void leadingCommaForwardedHeaderAndStaleEvictionThresholdWork() {
    var millis = new java.util.concurrent.atomic.AtomicLong(1_000L);
    var clock =
        new java.time.Clock() {
          @Override
          public java.time.ZoneId getZone() {
            return java.time.ZoneOffset.UTC;
          }

          @Override
          public java.time.Clock withZone(java.time.ZoneId zone) {
            return this;
          }

          @Override
          public java.time.Instant instant() {
            return java.time.Instant.ofEpochMilli(millis.get());
          }
        };
    var xffLimiter =
        RateLimiter.builder()
            .permits(1)
            .burst(2)
            .period(Duration.ofSeconds(1))
            .trustedProxyHops(1)
            .maxTrackedKeys(1)
            .clock(clock)
            .build();
    var leadCommaReq = stubReq(Optional.empty(), List.of(",203.0.113.5"));
    assertThat(xffLimiter.tryAcquire(leadCommaReq).allowed()).isTrue();
    assertThat(xffLimiter.tryAcquire(leadCommaReq).allowed()).isTrue();
    assertThat(xffLimiter.tryAcquire(leadCommaReq).allowed()).isFalse();
    millis.addAndGet(1_500L);
    assertThat(xffLimiter.tryAcquire(stubReq(Optional.of("10.0.0.1"), List.of())).allowed())
        .isTrue();
    assertThat(xffLimiter.trackedKeyCount()).isEqualTo(1);
    // Exhaust the remaining overflowBucket token before staleThresholdMillis (2000ms) elapses
    assertThat(xffLimiter.tryAcquire(stubReq(Optional.of("10.0.0.9"), List.of())).allowed())
        .isTrue();
    assertThat(xffLimiter.tryAcquire(stubReq(Optional.of("10.0.0.9"), List.of())).allowed())
        .isFalse();
    millis.addAndGet(600L);
    // After staleThresholdMillis, stale entry is evicted so 10.0.0.2 gets a fresh bucket
    assertThat(xffLimiter.tryAcquire(stubReq(Optional.of("10.0.0.2"), List.of())).allowed())
        .isTrue();
    assertThat(xffLimiter.tryAcquire(stubReq(Optional.of("10.0.0.2"), List.of())).allowed())
        .isTrue();
    assertThat(xffLimiter.trackedKeyCount()).isEqualTo(1);
  }

  private static KestrelRequest stubReqWithHeader(String value) {
    return (KestrelRequest)
        java.lang.reflect.Proxy.newProxyInstance(
            KestrelRequest.class.getClassLoader(),
            new Class<?>[] {KestrelRequest.class},
            (p, m, a) ->
                switch (m.getName()) {
                  case "remoteAddress" -> Optional.empty();
                  case "headers" -> List.of();
                  case "header" -> Optional.ofNullable(value);
                  case "pathParam", "queryParam", "cookie" -> Optional.empty();
                  case "queryParams" -> List.of();
                  case "cookies" -> java.util.Map.of();
                  default -> null;
                });
  }

  private static KestrelRequest stubReq(Optional<String> remote, List<String> xff) {
    return (KestrelRequest)
        java.lang.reflect.Proxy.newProxyInstance(
            KestrelRequest.class.getClassLoader(),
            new Class<?>[] {KestrelRequest.class},
            (p, m, a) ->
                switch (m.getName()) {
                  case "remoteAddress" -> remote;
                  case "headers" -> a != null && a.length == 1 ? xff : java.util.Map.of();
                  case "header", "pathParam", "queryParam", "cookie" -> Optional.empty();
                  case "queryParams" -> List.of();
                  case "cookies" -> java.util.Map.of();
                  case "method" -> "GET";
                  case "path", "uri" -> "/";
                  case "body" -> "";
                  case "inputStream" -> java.io.InputStream.nullInputStream();
                  default -> null;
                });
  }
}
