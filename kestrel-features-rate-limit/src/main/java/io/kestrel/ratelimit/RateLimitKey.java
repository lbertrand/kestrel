package io.kestrel.ratelimit;

/** Built-in key extraction strategies for {@link RateLimiter}. */
public enum RateLimitKey {
  /** Partition buckets by client IP ({@code X-Forwarded-For} or {@code remoteAddress}). */
  IP,
  /** Partition buckets by authenticated {@code SecurityContext} principal subject. */
  PRINCIPAL,
  /** Partition buckets by a configured HTTP request header. */
  HEADER,
  /** Share a single global bucket across all requests. */
  GLOBAL
}
