package io.kestrel.ratelimit;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

/** Lock-free CAS token bucket. */
final class TokenBucket {

  private record BucketState(double tokens, long lastRefillMillis) {}

  private final AtomicReference<BucketState> state;

  TokenBucket(int initialTokens, long nowMillis) {
    this.state = new AtomicReference<>(new BucketState(initialTokens, nowMillis));
  }

  long lastRefillMillis() {
    return state.get().lastRefillMillis();
  }

  RateLimitDecision tryAcquire(long nowMillis, int maxBurst, double tokensPerMilli) {
    while (true) {
      BucketState current = state.get();
      long elapsed = Math.max(0L, nowMillis - current.lastRefillMillis());
      long nextTimestamp = Math.max(current.lastRefillMillis(), nowMillis);
      double refilled = Math.min(maxBurst, current.tokens() + (elapsed * tokensPerMilli));
      if (refilled >= 1.0d) {
        double nextTokens = refilled - 1.0d;
        if (state.compareAndSet(current, new BucketState(nextTokens, nextTimestamp))) {
          return RateLimitDecision.allowed((int) Math.floor(nextTokens), maxBurst);
        }
      } else {
        long retryMillis = Math.max(1L, (long) Math.ceil((1.0d - refilled) / tokensPerMilli));
        if (elapsed == 0L
            || state.compareAndSet(current, new BucketState(refilled, nextTimestamp))) {
          return RateLimitDecision.rejected(maxBurst, Duration.ofMillis(retryMillis));
        }
      }
    }
  }
}
