package io.kestrel.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import io.kestrel.Kestrel;
import io.kestrel.ProblemDetail;
import io.kestrel.http.HttpHeaderNames;
import io.kestrel.security.Principal;
import io.kestrel.security.SecurityContext;
import io.kestrel.testing.KestrelClient;

import org.junit.jupiter.api.Test;

class RateLimiterIntegrationTest {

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

    @Override
    public long millis() {
      return millis.get();
    }
  }

  @Test
  void enforcesRateLimitFilterWithHeadersAndRfc9457ProblemDetail() {
    MutableClock clock = new MutableClock();
    RateLimiter ipLimiter =
        RateLimiter.builder()
            .permits(2)
            .period(Duration.ofSeconds(10))
            .key(RateLimitKey.IP)
            .trustForwardedFor(true)
            .clock(clock)
            .build();
    RateLimiter headerLimiter =
        RateLimiter.builder()
            .permits(1)
            .period(Duration.ofSeconds(10))
            .keyHeader("X-Api-Key")
            .clock(clock)
            .build();
    RateLimiter globalLimiter =
        RateLimiter.builder()
            .permits(1)
            .period(Duration.ofSeconds(10))
            .key(RateLimitKey.GLOBAL)
            .clock(clock)
            .build();
    RateLimiter principalLimiter =
        RateLimiter.builder()
            .permits(1)
            .period(Duration.ofSeconds(10))
            .key(RateLimitKey.PRINCIPAL)
            .clock(clock)
            .build();
    RateLimiter exceptionLimiter =
        RateLimiter.builder()
            .permits(1)
            .period(Duration.ofSeconds(10))
            .keyExtractor(req -> req.queryParam("tenant").orElse("default"))
            .clock(clock)
            .build();

    Kestrel server =
        Kestrel.create()
            .port(0)
            .filter("/ip/*", ipLimiter.asFilter())
            .filter("/header/*", headerLimiter.asFilter())
            .filter("/global/*", globalLimiter.asFilter())
            .filter(
                "/principal/*",
                (req, res, chain) -> {
                  String user = req.header("X-User").orElse("");
                  if (!user.isBlank()) {
                    SecurityContext.runAs(
                        new Principal(user, Set.of(), Set.of(), Map.of()),
                        () -> {
                          if (principalLimiter.enforce(req, res)) {
                            chain.next();
                          }
                        });
                  } else if (principalLimiter.enforce(req, res)) {
                    chain.next();
                  }
                })
            .exceptionMapper(RateLimiter.exceptionMapper())
            .routes(
                r -> {
                  r.get("/ip/ping", (req, res) -> res.send("pong"));
                  r.get("/header/ping", (req, res) -> res.send("ok"));
                  r.get("/global/ping", (req, res) -> res.send("ok"));
                  r.get("/principal/ping", (req, res) -> res.send("ok"));
                  r.get(
                      "/throw",
                      (req, res) -> {
                        RateLimitDecision d = exceptionLimiter.tryAcquire(req);
                        if (!d.allowed()) {
                          throw new RateLimitExceededException("Exceeded", d);
                        }
                        res.send("ok");
                      });
                  r.get(
                      "/other-error",
                      (req, res) -> {
                        throw new IllegalStateException("unrelated");
                      });
                })
            .build();
    server.start();
    try {
      KestrelClient client = new KestrelClient(server.actualPort());

      // IP key with X-Forwarded-For (right-to-left 1 trusted proxy hop selects 203.0.113.10)
      client
          .get("/ip/ping")
          .header(HttpHeaderNames.X_FORWARDED_FOR, "198.51.100.99, 203.0.113.10")
          .exchange()
          .expectStatus(200)
          .expectHeader(RateLimiter.HEADER_LIMIT, "2")
          .expectHeader(RateLimiter.HEADER_REMAINING, "1");

      client
          .get("/ip/ping")
          .header(HttpHeaderNames.X_FORWARDED_FOR, "203.0.113.10")
          .exchange()
          .expectStatus(200)
          .expectHeader(RateLimiter.HEADER_REMAINING, "0");

      var rejected =
          client
              .get("/ip/ping")
              .header(HttpHeaderNames.X_FORWARDED_FOR, "203.0.113.10")
              .exchange()
              .expectStatus(429)
              .expectHeader(RateLimiter.HEADER_LIMIT, "2")
              .expectHeader(RateLimiter.HEADER_REMAINING, "0")
              .expectHeader(HttpHeaderNames.RETRY_AFTER, "5");
      ProblemDetail pd = rejected.expectProblemDetail(429).hasTitle("Too Many Requests").get();
      assertThat(pd.detail()).contains("Retry after 5s");

      // Different IP still has full quota (also exercises remoteAddress fallback)
      client.get("/ip/ping").exchange().expectStatus(200);

      // Advance clock past refill -> previously throttled IP succeeds again
      clock.advance(Duration.ofSeconds(10));
      client
          .get("/ip/ping")
          .header(HttpHeaderNames.X_FORWARDED_FOR, "203.0.113.10")
          .exchange()
          .expectStatus(200);

      // Header key, blank header, & missing header fallback
      client.get("/header/ping").header("X-Api-Key", "k1").exchange().expectStatus(200);
      client.get("/header/ping").header("X-Api-Key", "k1").exchange().expectStatus(429);
      client.get("/header/ping").header("X-Api-Key", " ").exchange().expectStatus(200);
      client.get("/header/ping").exchange().expectStatus(429);

      // Global key
      client.get("/global/ping").exchange().expectStatus(200);
      client.get("/global/ping").exchange().expectStatus(429);

      // Principal key (authenticated vs anonymous)
      client.get("/principal/ping").header("X-User", "alice").exchange().expectStatus(200);
      client.get("/principal/ping").header("X-User", "alice").exchange().expectStatus(429);
      client.get("/principal/ping").exchange().expectStatus(200);

      // RateLimitExceededException -> RateLimiter.exceptionMapper(), other exceptions ignored
      client.get("/throw?tenant=t1").exchange().expectStatus(200);
      client
          .get("/throw?tenant=t1")
          .exchange()
          .expectStatus(429)
          .expectProblemDetail(429)
          .hasTitle("Too Many Requests");
      client.get("/other-error").exchange().expectStatus(500);
    } finally {
      server.stop();
    }
  }
}
