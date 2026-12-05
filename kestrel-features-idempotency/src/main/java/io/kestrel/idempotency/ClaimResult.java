package io.kestrel.idempotency;

import java.util.Objects;

/** Result of claiming an idempotency key in {@link IdempotencyStore}. */
public sealed interface ClaimResult
    permits ClaimResult.Acquired,
        ClaimResult.InProgress,
        ClaimResult.Replay,
        ClaimResult.HashMismatch {

  /** Key was freshly claimed and the caller should execute the request handler. */
  record Acquired() implements ClaimResult {
    private static final Acquired INSTANCE = new Acquired();
  }

  /** Another concurrent request with the same key and hash is currently executing. */
  record InProgress() implements ClaimResult {
    private static final InProgress INSTANCE = new InProgress();
  }

  /**
   * Key was already completed with a matching request hash; caller should replay {@code record}.
   *
   * @param record Completed idempotency record.
   */
  record Replay(IdempotencyRecord record) implements ClaimResult {
    public Replay {
      Objects.requireNonNull(record, "record must not be null");
    }
  }

  /** Key already exists with a different request fingerprint. */
  record HashMismatch() implements ClaimResult {
    private static final HashMismatch INSTANCE = new HashMismatch();
  }

  /** Returns the singleton {@link Acquired} result. */
  static Acquired acquired() {
    return Acquired.INSTANCE;
  }

  /** Returns the singleton {@link InProgress} result. */
  static InProgress inProgress() {
    return InProgress.INSTANCE;
  }

  /**
   * Returns a {@link Replay} result wrapping {@code record}.
   *
   * @param record Completed idempotency record.
   * @return Replay result.
   */
  static Replay replay(IdempotencyRecord record) {
    return new Replay(record);
  }

  /** Returns the singleton {@link HashMismatch} result. */
  static HashMismatch hashMismatch() {
    return HashMismatch.INSTANCE;
  }
}
