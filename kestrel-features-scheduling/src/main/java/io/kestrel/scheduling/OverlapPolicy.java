package io.kestrel.scheduling;

/** Overlap policy applied when a scheduled task trigger fires while a previous run is active. */
public enum OverlapPolicy {
  /** Skip the new trigger and increment {@link TaskStats#skippedCount()} if already running. */
  SKIP_IF_RUNNING,
  /** Start a concurrent virtual thread execution even if a previous run is still active. */
  ALLOW_CONCURRENT
}
