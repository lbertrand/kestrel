package io.kestrel.scheduling;

import java.time.Duration;
import java.time.Instant;

import org.jspecify.annotations.Nullable;

/**
 * Immutable execution metrics snapshot for a registered {@link Scheduler} task.
 *
 * @param name Unique task name.
 * @param runCount Total number of completed and active executions started.
 * @param failureCount Total number of executions that threw an uncaught exception.
 * @param skippedCount Total number of triggers skipped due to {@link
 *     OverlapPolicy#SKIP_IF_RUNNING}.
 * @param running Whether at least one execution is currently active.
 * @param lastStartedAt Timestamp when the most recent run began, or {@code null} if never run.
 * @param lastCompletedAt Timestamp when the most recent run finished, or {@code null}.
 * @param lastDuration Elapsed duration of the most recent completed run, or {@code null}.
 * @param lastError Error message from the most recent failed run, or {@code null}.
 */
public record TaskStats(
    String name,
    long runCount,
    long failureCount,
    long skippedCount,
    boolean running,
    @Nullable Instant lastStartedAt,
    @Nullable Instant lastCompletedAt,
    @Nullable Duration lastDuration,
    @Nullable String lastError) {}
