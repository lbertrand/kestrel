package io.kestrel.idempotency;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

/**
 * Immutable record representing an idempotency key entry and its cached HTTP response.
 *
 * @param key Idempotency key value.
 * @param requestHash SHA-256 fingerprint of request method, path, and body.
 * @param state Current lifecycle state ({@link State#IN_PROGRESS} or {@link State#COMPLETED}).
 * @param status Cached HTTP response status code (0 while in progress).
 * @param headers Cached HTTP response headers.
 * @param body Cached HTTP response body bytes.
 * @param expiresAt Instant after which this entry is expired and may be evicted or reclaimed.
 */
@SuppressWarnings("ArrayRecordComponent")
public record IdempotencyRecord(
    String key,
    String requestHash,
    State state,
    int status,
    Map<String, String> headers,
    byte[] body,
    Instant expiresAt) {

  /** Lifecycle state of an idempotency record. */
  public enum State {
    IN_PROGRESS,
    COMPLETED
  }

  public IdempotencyRecord {
    if (key == null || key.isBlank()) {
      throw new IllegalArgumentException("key must not be null or blank");
    }
    if (requestHash == null || requestHash.isBlank()) {
      throw new IllegalArgumentException("requestHash must not be null or blank");
    }
    Objects.requireNonNull(state, "state must not be null");
    if (status < 0) {
      throw new IllegalArgumentException("status must be >= 0");
    }
    Objects.requireNonNull(headers, "headers must not be null");
    Objects.requireNonNull(body, "body must not be null");
    Objects.requireNonNull(expiresAt, "expiresAt must not be null");
    key = key.trim();
    requestHash = requestHash.trim();
    headers =
        headers.isEmpty() ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(headers));
    body = body.length == 0 ? new byte[0] : body.clone();
  }

  /** Returns a defensive copy of the cached response body bytes. */
  @Override
  public byte[] body() {
    return body.length == 0 ? body : body.clone();
  }

  @Override
  public boolean equals(@Nullable Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof IdempotencyRecord other)) {
      return false;
    }
    return status == other.status
        && key.equals(other.key)
        && requestHash.equals(other.requestHash)
        && state == other.state
        && headers.equals(other.headers)
        && Arrays.equals(body, other.body)
        && expiresAt.equals(other.expiresAt);
  }

  @Override
  public int hashCode() {
    return Objects.hash(key, requestHash, state, status, headers, Arrays.hashCode(body), expiresAt);
  }

  @Override
  public String toString() {
    return "IdempotencyRecord[key="
        + key
        + ", state="
        + state
        + ", status="
        + status
        + ", bodyLength="
        + body.length
        + ", expiresAt="
        + expiresAt
        + "]";
  }
}
