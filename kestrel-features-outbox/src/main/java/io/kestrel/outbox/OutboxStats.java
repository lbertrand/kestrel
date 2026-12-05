package io.kestrel.outbox;

/**
 * Snapshot of outbox event counts grouped by lifecycle status.
 *
 * @param pendingCount Number of {@link OutboxEvent.Status#PENDING} events.
 * @param publishedCount Number of {@link OutboxEvent.Status#PUBLISHED} events.
 * @param deadLetterCount Number of {@link OutboxEvent.Status#DEAD_LETTER} events.
 */
public record OutboxStats(long pendingCount, long publishedCount, long deadLetterCount) {

  public OutboxStats {
    if (pendingCount < 0) {
      throw new IllegalArgumentException("pendingCount must be >= 0");
    }
    if (publishedCount < 0) {
      throw new IllegalArgumentException("publishedCount must be >= 0");
    }
    if (deadLetterCount < 0) {
      throw new IllegalArgumentException("deadLetterCount must be >= 0");
    }
  }

  /** Returns the total number of outbox rows across all statuses. */
  public long totalCount() {
    return pendingCount + publishedCount + deadLetterCount;
  }
}
