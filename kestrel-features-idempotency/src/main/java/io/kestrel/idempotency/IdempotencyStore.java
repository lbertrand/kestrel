package io.kestrel.idempotency;

import java.time.Duration;
import java.util.Map;

/**
 * Zero-reflection SPI for storing, claiming, replaying, and abandoning HTTP {@code Idempotency-Key}
 * records.
 */
public interface IdempotencyStore {

  /**
   * Attempts to claim {@code key} for {@code requestHash} with time-to-live {@code ttl}.
   *
   * @param key Non-blank idempotency key.
   * @param requestHash SHA-256 request fingerprint.
   * @param ttl Positive entry time-to-live.
   * @return {@link ClaimResult} indicating whether to execute, wait/reject, or replay.
   */
  ClaimResult claim(String key, String requestHash, Duration ttl);

  /**
   * Marks an in-progress {@code key} as completed with its captured HTTP response.
   *
   * @param key Non-blank idempotency key.
   * @param status HTTP response status code.
   * @param headers Captured HTTP response headers.
   * @param body Captured HTTP response body bytes.
   * @param ttl Positive entry time-to-live from completion.
   */
  void complete(String key, int status, Map<String, String> headers, byte[] body, Duration ttl);

  /**
   * Marks an in-progress {@code key} owned by {@code requestHash} as completed with its captured
   * HTTP response.
   */
  default void complete(
      String key,
      String requestHash,
      int status,
      Map<String, String> headers,
      byte[] body,
      Duration ttl) {
    complete(key, status, headers, body, ttl);
  }

  /**
   * Releases an {@link IdempotencyRecord.State#IN_PROGRESS} key after an unhandled handler failure
   * so clients can safely retry. Completed records must not be removed.
   *
   * @param key Non-blank idempotency key.
   */
  void abandon(String key);

  /** Releases an {@link IdempotencyRecord.State#IN_PROGRESS} key owned by {@code requestHash}. */
  default void abandon(String key, String requestHash) {
    abandon(key);
  }
}
